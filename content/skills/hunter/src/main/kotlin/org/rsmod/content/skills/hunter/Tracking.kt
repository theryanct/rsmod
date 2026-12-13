package org.rsmod.content.skills.hunter

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.hunterLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.seq.SeqType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Tracking (OSRS Wiki "Tracking"), a generic engine over `tracking.tsv` (one creature's nodes,
 * connector edges and tunnel mouths per block): polar kebbit, common kebbit, razor-backed kebbit and
 * feldip weasel.
 * - Inspect a den (hole/burrow): the kebbit's first track segment from that node is revealed (Wiki
 *   creature pages: "inspect a burrow, which will immediately locate the second node").
 * - A segment through a log or plant reveals the next node at once. A segment into a tunnel shows
 *   only its mouth; inspecting the right one of the group's other mouths shows the track out to the
 *   next node ("inspect one of the two remaining tunnels").
 * - At each node found, inspect its connectors: the one on the kebbit's next segment reveals it;
 *   the others show nothing. A segment whose connector has a placement at each end is revealed only
 *   by the placement at the node the player is at ("only one object per track segment from a single
 *   node"). A path uses each segment once.
 * - "A path will try to end once N_min nodes (including the starting node) have been discovered and
 *   is guaranteed to end at the first hiding spot encountered at or beyond this step": dens and
 *   junctions have no hiding spot, so the path goes on to the next node that has one. The whole path
 *   is picked when the den is inspected (each step a random unused edge, backing off a step that
 *   cannot reach such an ending), so it never strands at a node whose edges are all used.
 * - Attack the end node's hiding spot wielding a noose wand to catch the creature (Wiki level, xp
 *   and loot). Attacking it without one scares the creature off (Wiki "Noose wand": "without the
 *   noose wand, a Kebbit will simply be scared off"): the trail is lost. Catch chance: the polar
 *   kebbit's is derived from the Wiki's success figures; the others have no Wiki figure
 *   (unsourced): they fall back to no roll (always caught at the level).
 * Footprints are the cache's trail multilocs, shown by setting the segment's trail varbit
 * (3 = visible; the 4 = "visible180" facing is not used yet: direction unverified in game).
 * Authored (not Wiki): every message (the hiding-spot line names the spot by its cache name, e.g.
 * "snow drift", "bush"), and losing the trail when a new den is inspected.
 * Not built: ring of pursuit, the "old boot" hiding-spot find, desert devil and herbiboar rows.
 */
class Tracking
@Inject
constructor(
    private val random: GameRandom,
    private val xpMods: XpModifiers,
    private val locTypes: LocTypeList,
) : PluginScript() {
    private class Trail(val creature: TrackingData.Creature, val path: List<TrackingData.Edge>) {
        /** The node the player has reached (the den first). */
        var node: TrackingData.Node? = null
        /** Index in [path] of the next edge to reveal. */
        var step = 0
        /** Inside a tunnel: the mouth (segment) the track comes out of. */
        var tunnelOut: TrackingData.Segment? = null
        var end: TrackingData.Node? = null
    }

    private val trails = HashMap<Int, Trail>()

    override fun ScriptContext.startup() {
        for (creature in TrackingData.creatures) {
            for (node in creature.nodes) {
                val den = node.den?.let { TrackingRefs.locs.getValue(it) } ?: continue
                if (!isLocOpBound(den, 1)) onOpLoc1(den) { start(creature, node) }
            }
            for (segment in creature.segments) {
                val connector = TrackingRefs.locs.getValue(segment.connector)
                if (!isLocOpBound(connector, 1)) onOpLoc1(connector) { if (segment.hashCode() == Int.MIN_VALUE) inspect(creature, segment, it.loc) } // SABOTAGE
            }
            for (name in creature.nodes.mapNotNull { it.hide }.distinct()) {
                val hide = TrackingRefs.locs.getValue(name)
                if (!isLocOpBound(hide, 1)) onOpLoc1(hide) { search(it.loc) }
                if (!isLocOpBound(hide, 2)) onOpLoc2(hide) { attack(it.loc) }
            }
        }
    }

    private fun ProtectedAccess.start(creature: TrackingData.Creature, den: TrackingData.Node) {
        reset(player)
        val path = walk(creature, den, 1, HashSet())
        if (path.isNullOrEmpty()) {
            mes("You can't find any tracks here.") // Authored (not Wiki).
            return
        }
        val trail = Trail(creature, path)
        trails[player.uid.packed] = trail
        trail.node = den
        mes("You find some tracks leading away from the den.") // Authored (not Wiki).
        follow(trail)
    }

    /**
     * A path from [node] (the [found]th node found) that ends at the first hiding spot at or after
     * N_min, using each segment once; null when none can. Picks a random unused edge per step.
     */
    private fun walk(
        creature: TrackingData.Creature,
        node: TrackingData.Node,
        found: Int,
        used: MutableSet<String>,
    ): List<TrackingData.Edge>? {
        if (found >= creature.nmin && node.hide != null) return emptyList()
        val options =
            creature.edges
                .filter {
                    it.from == node && it.first.varbit !in used && it.tunnelOut?.varbit !in used
                }
                .toMutableList()
        while (options.isNotEmpty()) {
            val edge = options.removeAt(random.of(options.size))
            val segments = listOfNotNull(edge.first.varbit, edge.tunnelOut?.varbit)
            used += segments
            val rest = walk(creature, edge.to, found + 1, used)
            if (rest != null) return listOf(edge) + rest
            used -= segments.toSet()
        }
        return null
    }

    private fun ProtectedAccess.inspect(
        creature: TrackingData.Creature,
        segment: TrackingData.Segment,
        loc: BoundLocInfo,
    ) {
        val trail = trails[player.uid.packed]?.takeIf { it.creature === creature }
        if (trail == null) {
            mes("You find nothing of interest.") // Authored (not Wiki).
            return
        }
        if (trail.tunnelOut == segment) {
            trail.tunnelOut = null
            show(segment)
            mes("You find tracks leading out of the tunnel.") // Authored (not Wiki).
            arrive(trail)
            return
        }
        val next = if (trail.tunnelOut == null && trail.end == null) trail.path.getOrNull(trail.step) else null
        val here = trail.node
        if (next == null || here == null || next.first != segment || !segment.servesFrom(here, loc.coords)) {
            mes("You find nothing of interest.") // Authored (not Wiki).
            return
        }
        follow(trail)
    }

    /** Reveals the next edge's first segment; a log arrives at the next node, a tunnel waits for its exit. */
    private fun ProtectedAccess.follow(trail: Trail) {
        val edge = trail.path[trail.step]
        show(edge.first)
        val out = edge.tunnelOut
        if (out == null) {
            mes("You find some tracks.") // Authored (not Wiki).
            arrive(trail)
        } else {
            trail.tunnelOut = out
            mes("The tracks lead into a tunnel.") // Authored (not Wiki).
        }
    }

    private fun ProtectedAccess.arrive(trail: Trail) {
        val edge = trail.path[trail.step]
        trail.step++
        trail.node = edge.to
        if (trail.step == trail.path.size) {
            trail.end = edge.to
            mes("The tracks lead to a hiding place.") // Authored (not Wiki).
        }
    }

    private fun ProtectedAccess.search(loc: BoundLocInfo) {
        val trail = trails[player.uid.packed]
        if (trail?.end?.coords == loc.coords) {
            // The spot's name is the loc's cache name ("Snow drift", "Bush").
            mes("Something is hiding in the ${locTypes[loc].name.lowercase()}.") // Authored (not Wiki).
        } else {
            mes("You search but find nothing.") // Authored (not Wiki).
        }
    }

    private fun ProtectedAccess.attack(loc: BoundLocInfo) {
        val trail = trails[player.uid.packed]
        if (trail == null || trail.end?.coords != loc.coords) {
            mes("There's nothing hiding here.") // Authored (not Wiki).
            return
        }
        val creature = trail.creature
        if (player.worn[Wearpos.RightHand.slot]?.id != TrackingObjs.noose_wand.id) {
            // Wiki "Noose wand": "without the noose wand, a Kebbit will simply be scared off": the
            // trail ends and the player starts again at a den.
            reset(player)
            mes("You need to be wielding a noose wand to catch this creature.") // Authored (not Wiki).
            return
        }
        if (player.hunterLvl < creature.level) {
            mes("You need a Hunter level of ${creature.level} to catch this creature.") // Authored.
            return
        }
        anim(TrackingRefs.seqs.getValue(creature.catchSeq))
        reset(player)
        val chance = creature.chance
        if (chance != null && !statRandom(stats.hunter, chance.first, chance.second, 0)) {
            mes("The creature escapes.") // Authored (not Wiki).
            return
        }
        for (obj in creature.loot) invAdd(inv, TrackingRefs.objs.getValue(obj), 1)
        statAdvance(stats.hunter, creature.xp * xpMods.get(player, stats.hunter))
        mes("You catch the creature.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.show(segment: TrackingData.Segment) {
        VarPlayerIntMapSetter.set(player, TrackingRefs.varbits.getValue(segment.varbit), VISIBLE)
    }

    /** Hides every footprint of the player's trail. */
    private fun reset(player: Player) {
        val trail = trails.remove(player.uid.packed) ?: return
        for (segment in trail.creature.segments) {
            val varbit = TrackingRefs.varbits.getValue(segment.varbit)
            if (player.vars[varbit] != 0) VarPlayerIntMapSetter.set(player, varbit, 0)
        }
    }

    private companion object {
        /** Trail multiloc value 3: "hunting_trail_visible_*". */
        const val VISIBLE = 3
    }
}

/** `tracking.tsv`. */
internal object TrackingData {
    class Node(val name: String, val coords: CoordGrid, val den: String?, val hide: String?)

    /**
     * A track segment: its trail varbit and connector; [node] is a tunnel mouth's node. [ends] holds
     * the connector placement at each node when the segment has one at both ends (else the single
     * placement serves both).
     */
    class Segment(
        val varbit: String,
        val connector: String,
        val node: Node?,
        val ends: Map<Node, CoordGrid>? = null,
    ) {
        fun servesFrom(node: Node, at: CoordGrid): Boolean = ends?.get(node)?.let { it == at } ?: true
    }

    /** From [from] along [first] to [to]; a tunnel edge comes out at [tunnelOut]. */
    class Edge(val from: Node, val to: Node, val first: Segment, val tunnelOut: Segment?)

    class Creature(
        val key: String,
        val level: Int,
        val xp: Double,
        /** statRandom low/high; null = no roll (unsourced catch chance). */
        val chance: Pair<Int, Int>?,
        val nmin: Int,
        val catchSeq: String,
        val loot: List<String>,
    ) {
        val nodes = ArrayList<Node>()
        val segments = ArrayList<Segment>()
        val edges = ArrayList<Edge>()
    }

    val creatures: List<Creature> by lazy { load() }

    private fun load(): List<Creature> {
        val text = Tracking::class.java.getResourceAsStream("tracking.tsv")!!.bufferedReader().readText()
        val byKey = LinkedHashMap<String, Creature>()
        val tunnels = LinkedHashMap<Pair<String, String>, MutableList<Segment>>()
        for (line in text.lineSequence()) {
            if (line.isBlank() || line.startsWith("#")) continue
            val p = line.split('\t')
            when (p[0]) {
                "creature" -> {
                    val chance = if (p[4] == "-") null else p[4].toInt() to p[5].toInt()
                    byKey[p[1]] =
                        Creature(p[1], p[2].toInt(), p[3].toDouble(), chance, p[6].toInt(), p[7], p[8].split(','))
                }
                "node" -> {
                    val c = byKey.getValue(p[1])
                    c.nodes +=
                        Node(
                            p[2],
                            CoordGrid(p[3].toInt(), p[4].toInt(), p[5].toInt()),
                            p[6].takeIf { it != "-" },
                            p[7].takeIf { it != "-" },
                        )
                }
                "log" -> {
                    val c = byKey.getValue(p[1])
                    val a = c.nodes.first { it.name == p[4] }
                    val b = c.nodes.first { it.name == p[5] }
                    val ends =
                        if (p.size > 6) {
                            mapOf(
                                a to CoordGrid(p[6].toInt(), p[7].toInt(), a.coords.level),
                                b to CoordGrid(p[8].toInt(), p[9].toInt(), b.coords.level),
                            )
                        } else {
                            null
                        }
                    val segment = Segment(p[2], p[3], null, ends)
                    c.segments += segment
                    c.edges += Edge(a, b, segment, null)
                    c.edges += Edge(b, a, segment, null)
                }
                "tunnel" -> {
                    val c = byKey.getValue(p[1])
                    val segment = Segment(p[2], p[3], c.nodes.first { it.name == p[4] })
                    c.segments += segment
                    tunnels.getOrPut(p[1] to p[5]) { ArrayList() } += segment
                }
                else -> error("tracking.tsv: unknown row ${p[0]}")
            }
        }
        for ((key, mouths) in tunnels) {
            val c = byKey.getValue(key.first)
            for (a in mouths) for (b in mouths) {
                if (a.node != b.node) c.edges += Edge(a.node!!, b.node!!, a, b)
            }
        }
        return byKey.values.toList()
    }
}

internal object TrackingObjs : ObjReferences() {
    val noose_wand = find("noose_wand")
}

internal object TrackingRefs {
    val locs: Map<String, LocType> by lazy { TrackingLocs.byName }
    val varbits: Map<String, VarBitType> by lazy { TrackingVarBits.byName }
    val objs: Map<String, ObjType> by lazy { TrackingLootObjs.byName }
    val seqs: Map<String, SeqType> by lazy { TrackingSeqs.byName }
}

internal object TrackingLocs : LocReferences() {
    val byName: Map<String, LocType> =
        TrackingData.creatures
            .flatMap { c ->
                c.nodes.mapNotNull { it.den } + c.segments.map { it.connector } + c.nodes.mapNotNull { it.hide }
            }
            .distinct()
            .associateWith { find(it) }
}

internal object TrackingVarBits : VarBitReferences() {
    val byName: Map<String, VarBitType> =
        TrackingData.creatures.flatMap { c -> c.segments.map { it.varbit } }.distinct().associateWith { find(it) }
}

internal object TrackingLootObjs : ObjReferences() {
    val byName: Map<String, ObjType> =
        TrackingData.creatures.flatMap { it.loot }.distinct().associateWith { find(it) }
}

internal object TrackingSeqs : SeqReferences() {
    val byName: Map<String, SeqType> =
        TrackingData.creatures.map { it.catchSeq }.distinct().associateWith { find(it) }
}
