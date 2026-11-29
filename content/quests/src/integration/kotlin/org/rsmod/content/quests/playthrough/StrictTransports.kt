package org.rsmod.content.quests.playthrough

import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * One way the strict walker can move other than walking: stand on [origin], use the real op, land
 * near [dest]. [cost] is in ticks, for the planner.
 */
internal sealed class TransportEdge {
    abstract val origin: CoordGrid
    abstract val dest: CoordGrid
    abstract val cost: Int
    abstract val desc: String

    /** A loc op (ladder, stairs, cave, shortcut...) from `loc_transports.tsv`. */
    class Loc(
        override val origin: CoordGrid,
        override val dest: CoordGrid,
        val locId: Int,
        val op: String,
        val skills: List<Pair<Int, String>>,
        override val cost: Int,
        val name: String,
    ) : TransportEdge() {
        override val desc: String
            get() = "$name ($locId) '$op' $origin -> $dest"
    }

    /**
     * An npc's travel op (a boat, a charter): [npc] is the world-spawned type at [origin], [op] its
     * shown op label, menus pick from [prefer] in order, [fare] coins are needed.
     */
    class Npc(
        override val origin: CoordGrid,
        override val dest: CoordGrid,
        val npc: String,
        val op: String,
        val prefer: List<String>,
        val fare: Int,
        override val cost: Int,
        val name: String,
    ) : TransportEdge() {
        override val desc: String
            get() = "$name ($npc) '$op' $origin -> $dest"
    }
}

/**
 * The server's real transport data for the strict planner:
 * - every row of generic-locs' `loc_transports.tsv` (what TransportFallback moves you by; doors
 *   are left to the walker's door handling);
 * - npc travel the server implements: the Port Sarim <-> Karamja boats (Pirate's Treasure's
 *   seamen / customs officer, "Travel", 30 coins), the Port Sarim <-> Entrana monks (Lost City,
 *   "Take-boat"), and the charter ships (content/travel/charter, "Charter" on the Trader
 *   crewmembers, `charter.tsv` fares).
 */
internal class TransportGraph(private val real: CollisionFlagMap) {
    val edges: List<TransportEdge> by lazy { locEdges() + npcEdges() }

    /** Edges by origin tile key ([key]). */
    val byOrigin: Map<Int, List<TransportEdge>> by lazy { edges.groupBy { key(it.origin) } }

    private fun locEdges(): List<TransportEdge> {
        val out = ArrayList<TransportEdge>()
        for (p in resourceRows(LOC_TRANSPORTS)) {
            if (p.size < 9) continue
            val id = p[0].toIntOrNull() ?: continue
            val op = p[1]
            if (op.equals("Open", ignoreCase = true) || op.equals("Close", ignoreCase = true)) continue
            val n = p.subList(2, 8).map { it.toIntOrNull() }
            if (n.any { it == null }) continue
            val origin = CoordGrid(n[0]!!, n[1]!!, n[2]!!)
            val dest = CoordGrid(n[3]!!, n[4]!!, n[5]!!)
            if (origin == dest) continue
            val skills = SKILL.findAll(p[8]).map { it.groupValues[1].toInt() to it.groupValues[2].lowercase() }.toList()
            val ticks = p.getOrNull(9)?.toIntOrNull() ?: 1
            out += TransportEdge.Loc(origin, dest, id, op, skills, ticks + OP_COST, p.getOrNull(10) ?: "loc")
        }
        return out
    }

    private fun npcEdges(): List<TransportEdge> {
        val out = ArrayList<TransportEdge>()
        fun spawns(prefix: String) = WorldNpcSpawns.all.filter { it.npc == prefix }
        for (name in KARAMJA_SEAMEN) {
            for (s in spawns(name)) out += npcEdge(s, TO_KARAMJA, "Travel", emptyList(), BOAT_FARE, "Karamja boat")
        }
        for (s in spawns("customs_officer")) out += npcEdge(s, TO_PORT_SARIM_KARAMJA, "Travel", emptyList(), BOAT_FARE, "Port Sarim boat")
        for (name in ENTRANA_MONKS) for (s in spawns(name)) out += npcEdge(s, TO_ENTRANA, "Take-boat", emptyList(), 0, "Entrana boat")
        for (name in SARIM_MONKS) for (s in spawns(name)) out += npcEdge(s, TO_PORT_SARIM_ENTRANA, "Take-boat", emptyList(), 0, "Entrana return boat")
        out += charterEdges()
        return out
    }

    private fun npcEdge(
        s: WorldNpcSpawns.Spawn,
        dest: CoordGrid,
        op: String,
        prefer: List<String>,
        fare: Int,
        name: String,
    ): TransportEdge.Npc = TransportEdge.Npc(s.coords, dest, s.npc, op, prefer, fare, SAIL_COST, name)

    private class Port(val key: String, val name: String, val x: Int, val z: Int)

    private fun charterEdges(): List<TransportEdge> {
        val rows = resourceRows(CHARTER)
        val ports = rows.filter { it.size >= 5 && it[0] == "dest" }.map { Port(it[1], it[2], it[3].toInt(), it[4].toInt()) }
        val byKey = ports.associateBy { it.key }
        val fares = rows.filter { it.size >= 4 && it[0] == "fare" }
        val out = ArrayList<TransportEdge>()
        val crew = WorldNpcSpawns.all.filter { it.npc.startsWith(CHARTER_CREW) }
        for (s in crew) {
            val port =
                ports.minByOrNull { maxOf(kotlin.math.abs(it.x - s.coords.x), kotlin.math.abs(it.z - s.coords.z)) }
                    ?.takeIf { maxOf(kotlin.math.abs(it.x - s.coords.x), kotlin.math.abs(it.z - s.coords.z)) <= PORT_RADIUS }
                    ?: continue
            for (f in fares.filter { it[1] == port.key }) {
                val to = byKey[f[2]] ?: continue
                val coins = f[3].toIntOrNull() ?: continue
                val dest = nearestWalkable(CoordGrid(to.x, to.z, 0))
                out += TransportEdge.Npc(
                    s.coords, dest, s.npc, "Charter", listOf(to.name, "More destinations"), coins, SAIL_COST,
                    "charter ${port.name} -> ${to.name}",
                )
            }
        }
        return out
    }

    /** As the charter script lands you: the walkable tile nearest the Wiki pin (radius 5). */
    private fun nearestWalkable(pin: CoordGrid): CoordGrid {
        for (r in 0..5) {
            for (dx in -r..r) {
                for (dz in -r..r) {
                    if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dz)) != r) continue
                    val t = pin.translate(dx, dz)
                    if (!real.isZoneAllocated(t.x, t.z, t.level)) continue
                    if ((real[t.x, t.z, t.level] and (CollisionFlag.BLOCK_WALK or CollisionFlag.LOC)) == 0) return t
                }
            }
        }
        return pin
    }

    private fun resourceRows(path: String): List<List<String>> {
        val loader = Thread.currentThread().contextClassLoader ?: TransportGraph::class.java.classLoader
        val stream = loader.getResourceAsStream(path) ?: return emptyList()
        return stream.bufferedReader().use { it.readLines() }
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.split('\t') }
    }

    companion object {
        fun key(c: CoordGrid): Int = key(c.x, c.z, c.level)

        fun key(x: Int, z: Int, level: Int): Int = (level shl 28) or (x shl 14) or z

        const val LOC_TRANSPORTS = "org/rsmod/content/generic/locs/transports/loc_transports.tsv"
        const val CHARTER = "org/rsmod/content/travel/charter/charter.tsv"
        const val CHARTER_CREW = "sailing_transport_trader_stan_crew_"
        const val PORT_RADIUS = 32
        const val OP_COST = 2
        const val SAIL_COST = 20
        const val BOAT_FARE = 30
        val SKILL = Regex("""(\d+)\s+([A-Za-z]+)""")
        val KARAMJA_SEAMEN = listOf("seaman_lorris", "seaman_thresnor", "captain_tobias")
        val ENTRANA_MONKS = listOf("shipmonk", "shipmonk1_b", "shipmonk1_c")
        val SARIM_MONKS = listOf("shipmonk2", "shipmonk2_b", "shipmonk2_c")
        /** PiratesTreasure's TO_KARAMJA / TO_PORT_SARIM, LostCity's TO_ENTRANA / TO_PORT_SARIM. */
        val TO_KARAMJA = CoordGrid(2953, 3147, 0)
        val TO_PORT_SARIM_KARAMJA = CoordGrid(3029, 3217, 0)
        val TO_ENTRANA = CoordGrid(2834, 3335, 0)
        val TO_PORT_SARIM_ENTRANA = CoordGrid(3048, 3234, 0)
    }
}
