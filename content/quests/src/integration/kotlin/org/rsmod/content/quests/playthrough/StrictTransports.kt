package org.rsmod.content.quests.playthrough

import org.rsmod.content.travel.desert.ShantayNames
import org.rsmod.content.travel.desert.Station
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * A loc_transports row's (op, label) as the loc shows it. The generator split Shortest Path's "Walk through Cave
 * entrance 2903" at the first space, into op "Walk" + label "through Cave entrance", an op no loc has, so the walker
 * never found Legends' cave exit (strict run 52144704428 step 142: no route out of the shaman's cave). A label that
 * starts with one of [SP_OP_WORDS] gives that word back to the op. A rejoined op the loc still doesn't show is planned
 * around (TRANSPORT_MISSING), as before.
 */
internal fun spOption(op: String, label: String): Pair<String, String> {
    val word = label.substringBefore(' ')
    return if (' ' in label && word in SP_OP_WORDS) "$op $word" to label.substringAfter(' ') else op to label
}

/** The generated rows' split-off second words (loc_transports.tsv: Walk through, Jump on/off, Climb up/down). */
private val SP_OP_WORDS = setOf("through", "on", "off", "up", "down")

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
        /** An item the real op takes (the Shantay pass): the plan uses the edge only while it is held. */
        val requires: String? = null,
    ) : TransportEdge() {
        override val desc: String
            get() = "$name ($locId) '$op' $origin -> $dest"

        /** Whether the planner may use this edge holding [held] (internal item names). */
        fun usableWith(held: Set<String>): Boolean = requires == null || requires in held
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
        /** A charter leg's charter.tsv destination key: usable only while CharterQuestGates lets the player sail there. */
        val charterTo: String? = null,
    ) : TransportEdge() {
        override val desc: String
            get() = "$name ($npc) '$op' $origin -> $dest"
    }
}

/**
 * A teleport usable from anywhere (a long leg): a standard-spellbook spell cast through the magic
 * tab button ([component], [runes] + [magic] granted if missing) or a jewellery Rub with its
 * destination menu pick ([obj] granted if missing, [label] picked). [origin] is unused.
 */
internal class TeleportEdge(
    override val dest: CoordGrid,
    val component: String?,
    val runes: Map<String, Int>,
    val magic: Int,
    val obj: String?,
    val label: String?,
    override val cost: Int,
    val name: String,
    /** The quest varp and value the spell needs (TeleportQuestGate), or null. */
    val quest: Pair<String, Int>? = null,
) : TransportEdge() {
    override val origin: CoordGrid
        get() = dest

    override val desc: String
        get() = "$name -> $dest"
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
internal class TransportGraph(
    private val real: CollisionFlagMap,
    /** A loc id's internal name (the walker's loc types), for the item-gated crossings. */
    private val locName: (Int) -> String? = { null },
) {
    val edges: List<TransportEdge> by lazy { locEdges() + npcEdges() }

    /** Teleports usable from anywhere: standard spellbook spells and teleport jewellery. */
    val teleports: List<TeleportEdge> by lazy { spellEdges() + jewelleryEdges() }

    private fun spellEdges(): List<TeleportEdge> =
        SPELLS.map { (name, dest, runes, magic, quest) ->
            TeleportEdge(dest, "magic_spellbook:${name}_teleport", runes, magic, null, null, TELEPORT_COST, "${name.replaceFirstChar { it.uppercase() }} Teleport", quest)
        }

    /**
     * teleport-jewellery's `jewellery.tsv`: the highest-charge item of each family the walker uses,
     * every destination with no quest/unlock note.
     */
    private fun jewelleryEdges(): List<TeleportEdge> {
        val rows = resourceRows(JEWELLERY)
        val out = ArrayList<TeleportEdge>()
        for (family in JEWELLERY_FAMILIES) {
            val item =
                rows.filter { it.size >= 4 && it[0] == "ITEM" && it[1] == family }
                    .maxByOrNull { it[3].toIntOrNull() ?: 0 }
                    ?.takeIf { (it[3].toIntOrNull() ?: 0) > 0 } ?: continue
            for (d in rows.filter { it.size >= 7 && it[0] == "DEST" && it[1] == family }) {
                val notes = d.getOrNull(8).orEmpty().lowercase()
                if ("require" in notes || "unlocked" in notes || "unverified" in notes) continue
                val x = d[4].toIntOrNull() ?: continue
                val z = d[5].toIntOrNull() ?: continue
                val level = d[6].toIntOrNull() ?: 0
                out += TeleportEdge(CoordGrid(x, z, level), null, emptyMap(), 0, item[2], d[3], TELEPORT_COST, "${item[5]} Rub > ${d[3]}")
            }
        }
        return out
    }

    /** Edges by origin tile key ([key]). */
    val byOrigin: Map<Int, List<TransportEdge>> by lazy { edges.groupBy { key(it.origin) } }

    private fun locEdges(): List<TransportEdge> {
        val out = ArrayList<TransportEdge>()
        // "Open" and "Close" are the walker's door handling, except the free doors of LOC_OPEN.
        val rows =
            LOC_TRANSPORTS.flatMap { resourceRows(it) }
                .filterNot { it.getOrNull(1).equals("Open", ignoreCase = true) || it.getOrNull(1).equals("Close", ignoreCase = true) } +
                resourceRows(LOC_OPEN).filter { it.getOrNull(11).isNullOrBlank() }
        for (p in rows) {
            if (p.size < 9) continue
            val id = p[0].toIntOrNull() ?: continue
            val n = p.subList(2, 8).map { it.toIntOrNull() }
            if (n.any { it == null }) continue
            val origin = CoordGrid(n[0]!!, n[1]!!, n[2]!!)
            val dest = CoordGrid(n[3]!!, n[4]!!, n[5]!!)
            if (origin == dest) continue
            val skills = SKILL.findAll(p[8]).map { it.groupValues[1].toInt() to it.groupValues[2].lowercase() }.toList()
            val ticks = p.getOrNull(9)?.toIntOrNull() ?: 1
            val (op, label) = spOption(p[1], p.getOrNull(10) ?: "loc")
            out += TransportEdge.Loc(origin, dest, id, op, skills, ticks + OP_COST, label)
            // The Shantay gate's rows run north (out of the desert, free); going south takes a pass
            // (ShantayPass.kt). Plan the way back as the same rows reversed, gated on the pass; the
            // crossing itself still runs through the real ShantayPass op.
            if (locName(id) == ShantayNames.DOORWAY) {
                out += TransportEdge.Loc(dest, origin, id, op, skills, ticks + OP_COST, "$label (south)", ShantayNames.PASS)
            }
        }
        for ((id, op, from, to) in GRAND_TREE_LADDER) {
            out += TransportEdge.Loc(LADDER_TILE.copy(level = from), LADDER_TILE.copy(level = to), id, op, emptyList(), 1 + OP_COST, "Grand Tree ladder")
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
        out += carpetEdges()
        return out
    }

    /**
     * Ali Morrisane's magic carpets, as the server implements them (content/travel/desert
     * MagicCarpets.kt; Wiki "Magic carpet" and Transcript:Rug Merchant for the stops, the 200 coin
     * fare and the destination options): the Shantay Pass hub to north Pollnivneach, and the south
     * Pollnivneach hub to Sophanem and back (Sophanem needs Icthlarin's Little Helper, which the
     * quest under test must have done; edgeUsable does not check it, the real op refuses without it).
     * Nothing is copied: each station's tile and menu option is [Station]'s own (public in
     * MagicCarpets.kt), the origin is the Rug Merchant world spawn nearest that station, and the
     * landing is MagicCarpets' own (the walkable tile next to the destination merchant).
     * [CARPET_COST] is a planner weight (the real rides take 58 to 72 ticks), not a source value.
     */
    private fun carpetEdges(): List<TransportEdge> {
        val out = ArrayList<TransportEdge>()
        val sellers = WorldNpcSpawns.all.filter { it.npc.startsWith(CARPET_SELLER) }
        for (leg in CARPET_LEGS) {
            fun gap(c: CoordGrid, o: CoordGrid) = maxOf(kotlin.math.abs(c.x - o.x), kotlin.math.abs(c.z - o.z))
            val spawn =
                sellers.minByOrNull { gap(it.coords, leg.from.merchant) }
                    ?.takeIf { gap(it.coords, leg.from.merchant) <= CARPET_RADIUS } ?: continue
            val dest = nearestWalkable(leg.to.merchant.translate(1, 0))
            out += TransportEdge.Npc(spawn.coords, dest, spawn.npc, "Travel", listOf(leg.option), CARPET_FARE, CARPET_COST, leg.name)
        }
        return out
    }

    private class CarpetLeg(val from: Station, val to: Station, val option: String, val name: String)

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
                    charterTo = to.key,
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

        const val JEWELLERY = "org/rsmod/content/other/teleportjewellery/jewellery.tsv"
        const val TELEPORT_COST = 12
        val JEWELLERY_FAMILIES = listOf("games_necklace", "ring_of_dueling", "amulet_of_glory", "skills_necklace", "combat_bracelet")

        private data class Spell(
            val name: String,
            val dest: CoordGrid,
            val runes: Map<String, Int>,
            val magic: Int,
            val quest: Pair<String, Int>? = null,
        )

        /**
         * Wiki runes and levels; landing tiles as MagicUtilityScript binds them; quest gates as
         * TeleportQuestGate (a locked spell is no leg: GodWarsDungeonTest planned Trollheim).
         */
        private val SPELLS =
            listOf(
                Spell("varrock", CoordGrid(3213, 3424, 0), mapOf("lawrune" to 1, "airrune" to 3, "firerune" to 1), 25),
                Spell("lumbridge", CoordGrid(3222, 3218, 0), mapOf("lawrune" to 1, "airrune" to 3, "earthrune" to 1), 31),
                Spell("falador", CoordGrid(2964, 3378, 0), mapOf("lawrune" to 1, "airrune" to 3, "waterrune" to 1), 37),
                Spell("camelot", CoordGrid(2757, 3479, 0), mapOf("lawrune" to 1, "airrune" to 5), 45),
                Spell("ardougne", CoordGrid(2662, 3305, 0), mapOf("lawrune" to 2, "waterrune" to 2), 51, "elenaquest" to 30),
                Spell("watchtower", CoordGrid(2546, 3114, 2), mapOf("lawrune" to 2, "earthrune" to 2), 58, "itwatchtower" to 14),
                Spell("trollheim", CoordGrid(2890, 3678, 0), mapOf("lawrune" to 2, "firerune" to 2), 61, "eadgar_quest" to 110),
            )

        /** The generated rows and the hand-kept ones (TransportFallback reads both). */
        val LOC_TRANSPORTS =
            listOf(
                "org/rsmod/content/generic/locs/transports/loc_transports.tsv",
                "org/rsmod/content/generic/locs/transports/loc_transports_hand.tsv",
            )
        private data class Rung(val id: Int, val op: String, val from: Int, val to: Int)

        /**
         * The Grand Tree's ladder, which the general ladder code climbs: the travel data has it under other ids (16683,
         * 16684, 2884, 16679) than our map, so the planner found no way up to Charlie. The climb itself is the real op.
         */
        private val GRAND_TREE_LADDER =
            listOf(
                Rung(4458, "Top-Floor", 0, 3), Rung(4458, "Climb-up", 0, 1),
                Rung(56233, "Climb-up", 1, 2), Rung(56233, "Climb-down", 1, 0),
                Rung(56232, "Climb-up", 2, 3), Rung(56232, "Climb-down", 2, 1),
                Rung(56229, "Climb-down", 3, 2), Rung(56229, "Bottom-Floor", 3, 0),
            )
        private val LADDER_TILE = CoordGrid(2466, 3494, 0)

        /** Gates and doors whose "Open" takes the player through; the ones with a quest gate are left out. */
        const val LOC_OPEN = "org/rsmod/content/generic/locs/transports/loc_transports_open.tsv"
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

        /** The legs the strict walker may ride (MagicCarpets.kt's menus: its Station texts). */
        private val CARPET_LEGS =
            listOf(
                CarpetLeg(Station.Shantay, Station.PollnivneachNorth, Station.PollnivneachNorth.optionText, "carpet Shantay Pass -> Pollnivneach"),
                // The ride back (MagicCarpets.kt: PollnivneachNorth -> Shantay, 58 ticks; Wiki "Magic carpet"): without it
                // the way home from Sophanem was the whole desert on foot (A Tail of Two Cats, after the Sphinx).
                CarpetLeg(Station.PollnivneachNorth, Station.Shantay, Station.PollnivneachNorth.backOption, "carpet Pollnivneach -> Shantay Pass"),
                CarpetLeg(Station.PollnivneachSouth, Station.Sophanem, Station.Sophanem.optionText, "carpet Pollnivneach -> Sophanem"),
                CarpetLeg(Station.Sophanem, Station.PollnivneachSouth, Station.Sophanem.backOption, "carpet Sophanem -> Pollnivneach"),
            )
        const val CARPET_SELLER = "magic_carpet_seller"
        const val CARPET_RADIUS = 12
        const val CARPET_FARE = 200
        const val CARPET_COST = 60
    }
}
