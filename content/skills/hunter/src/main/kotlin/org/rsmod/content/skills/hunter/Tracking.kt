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
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.seq.SeqType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Tracking (OSRS Wiki "Tracking"), a generic engine over `tracking.tsv` (one creature's nodes,
 * hollow-log edges and tunnel mouths per block; polar kebbits first):
 * - Inspect a den (hole/burrow): the kebbit's first track segment from that node is revealed.
 * - A segment through a log reveals the next node at once. A segment into a tunnel shows only its
 *   mouth; inspecting the right one of the group's other mouths shows the track out to the next
 *   node ("inspect one of the two remaining tunnels").
 * - At each node found, inspect its connectors: the one on the kebbit's next segment reveals it;
 *   the others show nothing. A path uses each segment once.
 * - Once N_min nodes (counting the first) are found, that node's hiding spot is the end: Attack it
 *   wielding a noose wand to catch the kebbit (Wiki level, xp, loot and success chart).
 * Footprints are the cache's trail multilocs, shown by setting the segment's trail varbit
 * (3 = visible; the 4 = "visible180" facing is not used yet: direction unverified in game).
 * Authored (not Wiki): every message, and losing the trail when a new den is inspected.
 * Not built: ring of pursuit, the "old boot" hiding-spot find, other kebbits' rows.
 */
class Tracking
@Inject
constructor(private val random: GameRandom, private val xpMods: XpModifiers) : PluginScript() {
    private class Trail(val creature: TrackingData.Creature) {
        var node: TrackingData.Node? = null
        val used = HashSet<String>()
        var found = 0
        /** The next segment to reveal at [node] (inspect its connector), and its edge. */
        var next: TrackingData.Edge? = null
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
                if (!isLocOpBound(connector, 1)) onOpLoc1(connector) { inspect(creature, segment) }
            }
            val hide = TrackingRefs.locs.getValue(creature.hideLoc)
            if (!isLocOpBound(hide, 1)) onOpLoc1(hide) { search(creature, it.loc) }
            if (!isLocOpBound(hide, 2)) onOpLoc2(hide) { attack(creature, it.loc) }
        }
    }

    private fun ProtectedAccess.start(creature: TrackingData.Creature, node: TrackingData.Node) {
        reset(player)
        val trail = Trail(creature)
        trails[player.uid.packed] = trail
        trail.node = node
        trail.found = 1
        val edge = pick(trail, node)
        if (edge == null) {
            mes("You can't find any tracks here.") // Authored (not Wiki).
            return
        }
        mes("You find some tracks leading away from the den.") // Authored (not Wiki).
        follow(trail, edge)
    }

    private fun ProtectedAccess.inspect(creature: TrackingData.Creature, segment: TrackingData.Segment) {
        val trail = trails[player.uid.packed]?.takeIf { it.creature === creature }
        val out = trail?.tunnelOut
        if (trail != null && out == segment) {
            trail.tunnelOut = null
            show(segment)
            trail.used += segment.varbit
            mes("You find tracks leading out of the tunnel.") // Authored (not Wiki).
            arrive(trail, segment.node!!)
            return
        }
        val next = trail?.next
        if (trail == null || next == null || next.first != segment) {
            mes("You find nothing of interest.") // Authored (not Wiki).
            return
        }
        trail.next = null
        follow(trail, next)
    }

    /** Reveals [edge]'s first segment; a log arrives at the next node, a tunnel waits for its exit. */
    private fun ProtectedAccess.follow(trail: Trail, edge: TrackingData.Edge) {
        show(edge.first)
        trail.used += edge.first.varbit
        val out = edge.tunnelOut
        if (out == null) {
            mes("You find some tracks.") // Authored (not Wiki).
            arrive(trail, edge.to)
        } else {
            trail.tunnelOut = out
            mes("The tracks lead into a tunnel.") // Authored (not Wiki).
        }
    }

    private fun ProtectedAccess.arrive(trail: Trail, node: TrackingData.Node) {
        trail.node = node
        trail.found++
        val next = if (trail.found >= trail.creature.nmin) null else pick(trail, node)
        if (next == null) {
            trail.end = node
            mes("The tracks lead to a hiding place.") // Authored (not Wiki).
            return
        }
        trail.next = next
    }

    private fun pick(trail: Trail, node: TrackingData.Node): TrackingData.Edge? {
        val edges =
            trail.creature.edges.filter {
                it.from == node && it.first.varbit !in trail.used && it.tunnelOut?.varbit !in trail.used
            }
        return if (edges.isEmpty()) null else edges[random.of(edges.size)]
    }

    private fun ProtectedAccess.search(creature: TrackingData.Creature, loc: BoundLocInfo) {
        val trail = trails[player.uid.packed]
        if (trail?.creature === creature && trail.end?.coords == loc.coords) {
            mes("Something is hiding in the snow drift.") // Authored (not Wiki).
        } else {
            mes("You search but find nothing.") // Authored (not Wiki).
        }
    }

    private fun ProtectedAccess.attack(creature: TrackingData.Creature, loc: BoundLocInfo) {
        val trail = trails[player.uid.packed]
        if (trail?.creature !== creature || trail.end?.coords != loc.coords) {
            mes("There's nothing hiding here.") // Authored (not Wiki).
            return
        }
        if (player.worn[Wearpos.RightHand.slot]?.id != TrackingObjs.noose_wand.id) {
            mes("You need to be wielding a noose wand to catch this creature.") // Authored (not Wiki).
            return
        }
        if (player.hunterLvl < creature.level) {
            mes("You need a Hunter level of ${creature.level} to catch this creature.") // Authored.
            return
        }
        anim(TrackingRefs.seqs.getValue(creature.catchSeq))
        reset(player)
        if (!statRandom(stats.hunter, creature.low, creature.high, 0)) {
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
    class Node(val name: String, val coords: CoordGrid, val den: String?)

    /** A track segment: its trail varbit and connector; [node] is a tunnel mouth's node. */
    class Segment(val varbit: String, val connector: String, val node: Node?)

    /** From [from] along [first] to [to]; a tunnel edge comes out at [tunnelOut]. */
    class Edge(val from: Node, val to: Node, val first: Segment, val tunnelOut: Segment?)

    class Creature(
        val key: String,
        val level: Int,
        val xp: Double,
        val low: Int,
        val high: Int,
        val nmin: Int,
        val hideLoc: String,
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
                "creature" ->
                    byKey[p[1]] =
                        Creature(
                            p[1], p[2].toInt(), p[3].toDouble(), p[4].toInt(), p[5].toInt(), p[6].toInt(),
                            p[7], p[8], p[9].split(','),
                        )
                "node" -> {
                    val c = byKey.getValue(p[1])
                    c.nodes += Node(p[2], CoordGrid(p[3].toInt(), p[4].toInt(), p[5].toInt()), p[6].takeIf { it != "-" })
                }
                "log" -> {
                    val c = byKey.getValue(p[1])
                    val a = c.nodes.first { it.name == p[4] }
                    val b = c.nodes.first { it.name == p[5] }
                    val segment = Segment(p[2], p[3], null)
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
                in SpotTrackingData.ROWS -> Unit // Spot-graph trails: SpotTracking.kt.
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
            .flatMap { c -> c.nodes.mapNotNull { it.den } + c.segments.map { it.connector } + c.hideLoc }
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
