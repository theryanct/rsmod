package org.rsmod.content.quests.playthrough

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.AppenderBase
import java.util.PriorityQueue
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import org.rsmod.api.player.interact.LocInteractions
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.locs.manholes.TrapdoorPartners
import org.rsmod.content.travel.charter.CharterQuestGates
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.StepValidator
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag
import org.rsmod.routefinder.reach.ReachStrategy
import org.slf4j.LoggerFactory

/**
 * Where a strict-mode walk must end: on [target] itself ([exact]), or on a tile from which the
 * engine's reach check ([ReachStrategy]) reaches the [width] x [length] target with [shape] /
 * [angle] / [blockAccess] (shape -2: an npc, the exclusive rectangle). [side] keeps the old
 * runner's "which side of the wall" choice.
 */
internal class StrictGoal(
    val target: CoordGrid,
    val width: Int = 1,
    val length: Int = 1,
    val shape: Int = -1,
    val angle: Int = 0,
    val blockAccess: Int = 0,
    val exact: Boolean = false,
    val side: ((Int, Int) -> Boolean)? = null,
    val desc: String = target.toString(),
) {
    fun reached(flags: CollisionFlagMap, x: Int, z: Int, level: Int): Boolean {
        if (level != target.level) return false
        if (exact) return x == target.x && z == target.z
        if (side != null && !side.invoke(x, z)) return false
        return ReachStrategy.reached(
            flags = flags,
            level = level,
            srcX = x,
            srcZ = z,
            destX = target.x,
            destZ = target.z,
            destWidth = width,
            destLength = length,
            srcSize = 1,
            locAngle = angle,
            locShape = shape,
            blockAccessFlags = blockAccess,
        )
    }

    /** Chebyshev distance from (x, z) to the target's footprint. */
    fun distance(x: Int, z: Int): Int {
        val dx = if (x < target.x) target.x - x else if (x >= target.x + width) x - (target.x + width - 1) else 0
        val dz = if (z < target.z) target.z - z else if (z >= target.z + length) z - (target.z + length - 1) else 0
        return max(dx, dz)
    }
}

/** What clicking a closed twin's 'Open' did (the walker then uses, plans around, or fails). */
internal enum class TwinOpen {
    /** The row's open loc now shows: use the row's op. */
    OPENED,

    /** Refused with a reason the game gives (a level, an item, a quest): plan around it. */
    GATED,

    /** Nothing showed and no reason was given: a broken transport, never walked past. */
    BROKEN,
}

/** [reopened]: the row's loc is found after the Open; [said]: the game messages it showed. */
internal fun twinOpenOutcome(reopened: Boolean, said: List<String>, gateWords: List<String>): TwinOpen =
    when {
        reopened -> TwinOpen.OPENED
        said.any { m -> gateWords.any { m.contains(it, ignoreCase = true) } } -> TwinOpen.GATED
        else -> TwinOpen.BROKEN
    }

/**
 * Where a transport row's loc is looked for first, of several the same near its origin: the one nearest [origin],
 * except for a jump on one level ("Jump-To", "Jump-across", ...) when one of them stands on [origin] itself ([onOrigin]).
 * That loc is the rock under the player: stepping rocks share one id, and a jump to the rock stood on goes nowhere
 * (Ghosts Ahoy's rocks jump to the clicked rock: strict run 52079445491, step 51). There the one nearest [dest].
 */
internal fun edgeLocAnchor(origin: CoordGrid, dest: CoordGrid, op: String, onOrigin: Boolean): CoordGrid =
    if (onOrigin && origin.level == dest.level && op.trim().lowercase().startsWith("jump")) dest else origin

/** The type [loc] shows [player]: its multiloc form for the player's vars, else its own type. */
internal fun shownLocType(locTypes: LocTypeList, locInteractions: LocInteractions, player: Player, loc: BoundLocInfo): UnpackedLocType {
    val base = locTypes[loc]
    val shown = locInteractions.multiLoc(loc, base, player.vars) ?: return base
    return locTypes.types[shown.id] ?: base
}

/**
 * The op slot (1-based) on which [loc] offers a transport row's op ([matches]) for loc [locId], as
 * [player] sees it: a row on a multiloc's child reads the form the loc shows for the player's varp /
 * varbit state (that form must be the row's loc); a row on the multiloc itself (the parent id, as
 * TransportFallback keys it) reads the parent's own ops. Null when it doesn't offer it.
 */
internal fun shownEdgeSlot(
    locTypes: LocTypeList,
    locInteractions: LocInteractions,
    player: Player,
    loc: BoundLocInfo,
    locId: Int,
    matches: (String) -> Boolean,
): Int? {
    val shown = shownLocType(locTypes, locInteractions, player, loc)
    val type =
        when {
            shown.id == locId -> shown
            loc.id == locId -> locTypes[loc]
            else -> return null
        }
    val index = type.op.indexOfFirst { it != null && matches(it) }
    return if (index >= 0) index + 1 else null
}

/**
 * Strict mode's walking (README "Strict mode"): the player walks like a client would.
 *
 * - Region loading: the test world starts with no collision; [loadZone] copies the real map's
 *   collision (npc/player occupancy masked out) and every real loc of a zone into the test world,
 *   once per zone, for the zones around each walk's path (+ [CORRIDOR] tiles) and each target.
 * - Planning: an A* over the real map's collision ([StepValidator], the engine's own step rules),
 *   bounded to [MAX_NODES] tiles, where a wall loc with a door op (Open, Walk-through...) counts as
 *   passable. The engine's route finder only searches 128x128 tiles, so the plan is only a list
 *   of waypoints.
 * - Walking: each waypoint (at most [HOP] tiles apart) is a real `MoveGameClick` (ctrl: run)
 *   through the handler, the route request and PlayerMovementProcessor; ticks run back to back.
 *   A door on the path is opened with its real op first.
 * - Transports: if no path exists on this level (or the target is on another level), the
 *   nearest reachable ladder / stairs / trapdoor / cave loc whose op points the right way is
 *   used and the walk re-planned, at most [MAX_TRANSPORTS] times.
 * - Every walk has a tick budget; stuck walks fail with "[NO_ROUTE] no route from X to Y".
 */
internal class StrictWalker(
    private val scope: GameTestScope,
    private val deps: PlaythroughDeps,
    private val mapLocs: LocRegistry,
    private val real: CollisionFlagMap,
    private val log: (String) -> Unit,
    private val fail: (String) -> Nothing,
    /** Clicks op [slot] on the loc and drives what it opens, menus preferring the given labels. */
    private val useLoc: (BoundLocInfo, Int, List<String>) -> Unit,
    /** Uses an npc travel edge: the npc's op (fare coins topped up), its menus from the edge. */
    private val useNpc: (TransportEdge.Npc) -> Unit,
    /** The declared quest-only areas ([StrictTeleportArea]) a stuck walk may teleport into / out of. */
    private val teleportAreas: List<StrictTeleportArea> = emptyList(),
    /** Casts / rubs a [TeleportEdge] through its real button or op (what it needs granted, logged). */
    private val useTeleport: (TeleportEdge) -> Unit = {},
    /** The game messages the last loc / npc / teleport use showed (a refusal's reason). */
    private val lastMessages: () -> List<String> = { emptyList() },
) {
    /** Uses of each edge that slipped (a random failure, e.g. Troll Stronghold's rocks). */
    private val slips = HashMap<TransportEdge, Int>()

    /** Teleports used by the current [walkTo] (at most [MAX_TELEPORTS] per walk). */
    private var walkTeleports = 0

    private val graph: TransportGraph by lazy { TransportGraph(real) { id -> scope.locTypes.types[id]?.internalName } }

    /** Edges whose loc or op isn't in the test world (stale data): planned around. */
    private val deadEdges = HashSet<TransportEdge>()

    /** Game ticks spent walking (and on transports) so far. */
    var ticks: Int = 0
        private set

    var transportsUsed: Int = 0
        private set

    private val loaded = HashSet<Int>()
    private val realSteps = StepValidator(real)
    private val scopeSteps = StepValidator(deps.collision)
    private val blockedDoors = HashSet<Int>()
    private val doorCache = HashMap<Int, Set<Int>>()
    private val diagonalDoorCache = HashMap<Int, Set<Int>>()

    private val player
        get() = scope.player

    /* Region loading */

    fun loadAround(centre: CoordGrid, radius: Int) {
        for (zx in ((centre.x - radius) shr 3)..((centre.x + radius) shr 3)) {
            for (zz in ((centre.z - radius) shr 3)..((centre.z + radius) shr 3)) {
                loadZone(zx shl 3, zz shl 3, centre.level)
            }
        }
    }

    /** Whether [coords]' zone already holds its real collision and locs (copied by [loadZone]). */
    fun isLoaded(coords: CoordGrid): Boolean =
        ZoneKey.fromAbsolute(coords.x, coords.z, coords.level).packed in loaded

    /** Copies zone (x, z, level)'s real collision and locs into the test world (once). */
    fun loadZone(x: Int, z: Int, level: Int) {
        if (x < 0 || z < 0) return
        val key = ZoneKey.fromAbsolute(x, z, level)
        if (!loaded.add(key.packed)) return
        if (!real.isZoneAllocated(x, z, level)) return
        val baseX = x and 7.inv()
        val baseZ = z and 7.inv()
        val col = deps.collision
        col.allocateIfAbsent(baseX, baseZ, level)
        for (dx in 0 until 8) {
            for (dz in 0 until 8) {
                val flags = real[baseX + dx, baseZ + dz, level] and OCCUPANCY.inv()
                if (flags != 0) col.add(baseX + dx, baseZ + dz, level, flags)
            }
        }
        val present = scope.findLocs(CoordGrid(baseX, baseZ, level)).map { it.coords to it.layer }.toHashSet()
        for (loc in mapLocs.findAll(key)) {
            if (!present.add(loc.coords to loc.layer)) continue
            val type = scope.locTypes.types[loc.id] ?: continue
            scope.placeMapLoc(loc.coords, type, loc.shape, loc.angle)
        }
    }

    private fun loadCorridor(path: List<CoordGrid>) {
        var last: CoordGrid? = null
        for (tile in path) {
            if (last != null && last.level == tile.level && last.chebyshevDistance(tile) < 6) continue
            loadAround(tile, CORRIDOR)
            last = tile
        }
        path.lastOrNull()?.let { loadAround(it, CORRIDOR) }
    }

    /* Walking */

    /**
     * Walks to [goal] (see the class doc); returns once a tile [StrictGoal.reached] accepts is
     * stood on, or the nearest walkable tile within [NEAR] of the target when none reaches it (a
     * counter: the step's click then decides, as the engine's interaction route does live).
     */
    fun walkTo(goal: StrictGoal, transports: Boolean = true) {
        loadAround(goal.target, CORRIDOR)
        val start = player.coords
        val startTicks = ticks
        val tried = HashSet<Long>()
        walkTeleports = 0
        var replans = 0
        var hops = 0
        var transportTries = 0
        while (true) {
            settle()
            val here = player.coords
            if (goal.reached(deps.collision, here.x, here.z, here.level) || (goal.exact && here == goal.target)) return
            if (ticks - startTicks > WALK_TICK_BUDGET) {
                fail("[WALK_BUDGET] walk to ${goal.desc} from $start over $WALK_TICK_BUDGET ticks (at $here)")
            }
            val route = plan(here, goal, transports)
            if (route != null) {
                loadCorridor(route.tiles)
                when (follow(route)) {
                    Outcome.Done -> {
                        val now = player.coords
                        if (route.approx || goal.reached(deps.collision, now.x, now.z, now.level) || now == goal.target) {
                            if (route.approx) log("WARN no tile reaches ${goal.desc}; walked to $now (within $NEAR)")
                            return
                        }
                        if (++replans > MAX_REPLANS) {
                            if (declaredTeleport(start, goal)) return
                            fail("[NO_ROUTE] no route from $start to ${goal.desc}: walk stuck at ${player.coords}")
                        }
                    }
                    Outcome.Stuck ->
                        if (++replans > MAX_REPLANS) {
                            if (declaredTeleport(start, goal)) return
                            fail("[NO_ROUTE] no route from $start to ${goal.desc}: walk stuck at ${player.coords}")
                        }
                    Outcome.Moved ->
                        if (++hops > MAX_GRAPH_HOPS) {
                            if (declaredTeleport(start, goal)) return
                            fail("[NO_ROUTE] no route from $start to ${goal.desc}: over $MAX_GRAPH_HOPS transports (at ${player.coords})")
                        }
                }
                continue
            }
            if (!transports || transportTries++ >= MAX_TRANSPORTS || !transportHop(goal, tried)) {
                if (transports && declaredTeleport(start, goal)) return
                fail(
                    "[NO_ROUTE] no route from $start to ${goal.desc} (at ${player.coords}, ${transportsUsed} transport(s) used)" +
                        (lastSearch?.describe() ?: "")
                )
            }
        }
    }

    /**
     * A stuck walk from or into a declared quest-only area ([teleportAreas]): teleports next to the
     * goal (teleport-allowed, logged and listed in the report). False if no area covers it.
     */
    private fun declaredTeleport(start: CoordGrid, goal: StrictGoal): Boolean {
        if (!PlaythroughMode.walkTeleports) return false
        val here = player.coords
        val area = teleportAreas.firstOrNull { it.covers(here) || it.covers(start) || it.covers(goal.target) } ?: return false
        val dest = arrival(goal)
        loadAround(dest, CORRIDOR)
        with(scope) { player.teleport(dest) }
        scope.advance()
        ticks++
        val line = "$here -> $dest (${goal.desc}): ${area.reason}"
        log("teleport-allowed (quest-only area) $line")
        PlaythroughMode.strictTeleportsUsed += line
        return true
    }

    /** A real-map walkable tile that reaches [goal] (or its target itself). */
    private fun arrival(goal: StrictGoal): CoordGrid {
        val t = goal.target
        if (goal.exact) return t
        for (r in 1..NEAR + 1) {
            for (dx in -r..r + goal.width) {
                for (dz in -r..r + goal.length) {
                    val c = t.translate(dx, dz)
                    if (walkable(c.x, c.z, c.level) && goal.reached(real, c.x, c.z, c.level)) return c
                }
            }
        }
        return t
    }

    /** Closes an idle modal and lets a delay run out (a click is ignored while delayed). */
    private fun settle() {
        repeat(SETTLE_MAX) {
            if (player.ui.modals.isNotEmpty() && !player.isModalButtonProtected) {
                with(scope) { player.ifClose() }
            }
            if (!player.isDelayed && player.ui.modals.isEmpty()) return
            scope.advance()
            ticks++
        }
    }

    private enum class Outcome {
        Done,
        Stuck,
        /** A transport moved the player: plan again from where they landed. */
        Moved,
    }

    /** Walks [plan] (from the player's tile): walking legs, then its first transport. */
    private fun follow(plan: Plan): Outcome {
        val tiles = plan.tiles
        val edge = (0 until tiles.lastIndex).firstOrNull { it in plan.edges }
        val end = edge ?: tiles.lastIndex
        if (!followWalk(tiles.subList(0, end + 1))) return Outcome.Stuck
        if (edge == null) return Outcome.Done
        return useTransport(plan.edges.getValue(edge))
    }

    /** Uses [edge]'s real op from its origin; the player must be moved by it. */
    private fun useTransport(edge: TransportEdge): Outcome {
        if (player.coords != edge.origin && edge is TransportEdge.Loc && !walkHop(edge.origin)) return Outcome.Stuck
        loadAround(edge.dest, CORRIDOR)
        val before = player.coords
        log("transport: ${edge.desc}")
        when (edge) {
            is TransportEdge.Loc -> {
                var loc = edgeLoc(edge)
                if (loc == null) {
                    // The row is on an open trapdoor / manhole and the map holds its closed form:
                    // open it for real first (no teleport past it), then use the row's op.
                    val twin = closedTwin(edge)
                    if (twin != null) {
                        val (closed, openSlot) = twin
                        log("transport: open ${scope.locTypes[closed].internalName} at ${closed.coords} first (closed form of ${edge.locId})")
                        useLoc(closed, openSlot, emptyList())
                        settle()
                        loc = edgeLoc(edge)
                        val said = lastMessages()
                        when (twinOpenOutcome(loc != null, said, GATE_WORDS)) {
                            TwinOpen.OPENED -> {}
                            TwinOpen.GATED -> {
                                deadEdges += edge
                                log("WARN [TRANSPORT_GATED] ${edge.desc}: 'Open' refused: $said; planning around it")
                                return Outcome.Moved
                            }
                            TwinOpen.BROKEN ->
                                fail("[TRANSPORT_BROKEN] ${edge.desc}: 'Open' on ${scope.locTypes[closed].internalName} at ${closed.coords} did not show ${edge.locId} (messages: $said)")
                        }
                    }
                }
                if (loc == null) {
                    deadEdges += edge
                    log("WARN [TRANSPORT_MISSING] no loc ${edge.locId} with '${edge.op}' within $EDGE_RADIUS of ${edge.origin} in our map; planning around it")
                    return Outcome.Moved
                }
                val (bound, slot) = loc
                val prefer = if (edge.dest.level > edge.origin.level || edge.dest.z < edge.origin.z - 3000) UP_LABELS else DOWN_LABELS
                useLoc(bound, slot, prefer)
            }
            is TransportEdge.Npc -> useNpc(edge)
            is TeleportEdge -> {
                walkTeleports++
                useTeleport(edge)
            }
        }
        settle()
        val after = player.coords
        // Short transports (stiles, fences, levers) move one or two tiles: arriving at the edge's
        // destination counts, as does any level change or a longer move.
        val arrived = after != before && after.level == edge.dest.level && after.chebyshevDistance(edge.dest) <= 2
        val moved = arrived || after.level != before.level || after.chebyshevDistance(before) > 2
        if (!moved) {
            val said = lastMessages()
            // Refused with a reason the game gives (a level, an item, a quest): a requirement the
            // planner can't see, not a broken transport. Planned around, logged.
            if (said.any { m -> GATE_WORDS.any { m.contains(it, ignoreCase = true) } }) {
                deadEdges += edge
                log("WARN [TRANSPORT_GATED] ${edge.desc}: $said; planning around it")
                return Outcome.Moved
            }
            if (said.any { it.contains("slip", ignoreCase = true) } && (slips[edge] ?: 0) < MAX_SLIPS) {
                slips[edge] = (slips[edge] ?: 0) + 1
                log("WARN transport ${edge.desc} slipped (${said.lastOrNull()}); trying again")
                return Outcome.Moved
            }
            fail("[TRANSPORT_BROKEN] ${edge.desc}: the real op did nothing (player at $before before, $after after; messages: $said)")
        }
        if (after.level != edge.dest.level || after.chebyshevDistance(edge.dest) > EDGE_RADIUS) {
            log("WARN transport ${edge.desc} landed at $after, not near ${edge.dest}")
        }
        transportsUsed++
        loadAround(after, CORRIDOR)
        return Outcome.Moved
    }

    /**
     * The edge's loc in the test world near its origin, with the op slot matching its label: of several, the one
     * nearest [edgeLocAnchor] (a jump row's is the loc jumped to when one stands under the player).
     */
    private fun edgeLoc(edge: TransportEdge.Loc): Pair<BoundLocInfo, Int>? {
        loadAround(edge.origin, EDGE_RADIUS)
        val want = normalOp(edge.op)
        val near =
            zonesNear(edge.origin, EDGE_RADIUS)
                .flatMap { scope.findLocs(it) }
                .filter { it.coords.level == edge.origin.level && it.coords.chebyshevDistance(edge.origin) <= EDGE_RADIUS }
                .filter { matchesLoc(it.id, edge.locId) }
                .toList()
        val anchor = edgeLocAnchor(edge.origin, edge.dest, edge.op, onOrigin = near.any { it.coords == edge.origin })
        val found = near.sortedBy { it.coords.chebyshevDistance(anchor) }
        for (loc in found) {
            val bound = BoundLocInfo(loc, scope.locTypes[loc])
            val slot = shownEdgeSlot(scope.locTypes, deps.locInteractions, player, bound, edge.locId) { normalOp(it) == want }
            if (slot != null) return bound to slot
        }
        return null
    }

    private fun shownType(loc: BoundLocInfo): UnpackedLocType = shownLocType(scope.locTypes, deps.locInteractions, player, loc)

    /** Closed loc id -> its open form (TrapdoorFallback's cache pairs). */
    private val trapdoorOpens: Map<Int, Int> by lazy { TrapdoorPartners.opens(scope.locTypes) }

    /**
     * A closed trapdoor / manhole near [edge]'s origin whose open form is the row's loc, with its
     * 'Open' op slot; null when there is none.
     */
    private fun closedTwin(edge: TransportEdge.Loc): Pair<BoundLocInfo, Int>? {
        val closedIds = trapdoorOpens.filterValues { it == edge.locId }.keys
        if (closedIds.isEmpty()) return null
        val found =
            zonesNear(edge.origin, EDGE_RADIUS)
                .flatMap { scope.findLocs(it) }
                .filter { it.coords.level == edge.origin.level && it.coords.chebyshevDistance(edge.origin) <= EDGE_RADIUS }
                .sortedBy { it.coords.chebyshevDistance(edge.origin) }
        for (loc in found) {
            val type = shownType(BoundLocInfo(loc, scope.locTypes[loc]))
            if (type.id !in closedIds) continue
            val index = type.op.indexOfFirst { TrapdoorPartners.isOpen(it) }
            if (index >= 0) return BoundLocInfo(loc, scope.locTypes[loc]) to index + 1
        }
        return null
    }

    private fun matchesLoc(id: Int, wanted: Int): Boolean {
        if (id == wanted) return true
        val type = scope.locTypes.types[id] ?: return false
        return type.multiLocDefault == wanted || type.multiLoc.any { (it.toInt() and 0xFFFF) == wanted }
    }

    private fun zonesNear(c: CoordGrid, radius: Int): List<CoordGrid> {
        val out = ArrayList<CoordGrid>()
        for (zx in ((c.x - radius) shr 3)..((c.x + radius) shr 3)) {
            for (zz in ((c.z - radius) shr 3)..((c.z + radius) shr 3)) out += CoordGrid(zx shl 3, zz shl 3, c.level)
        }
        return out
    }

    /** Up/down synonyms share one label, as TransportFallback's rows do. */
    private fun normalOp(label: String): String =
        when (val l = label.trim().lowercase().replace(' ', '-')) {
            "climb-up", "walk-up", "go-up", "ascend", "climb-up-stairs" -> "~up"
            "climb-down", "walk-down", "go-down", "descend", "climb-down-stairs" -> "~down"
            else -> l
        }

    /** The internal names of the items in the player's inventory (not the bank or worn). */
    private fun heldItems(): Set<String> =
        player.inv.indices.mapNotNullTo(HashSet()) { slot -> player.inv[slot]?.let { scope.objTypes[it].internalName } }

    private fun edgeUsable(edge: TransportEdge): Boolean {
        if (edge in deadEdges) return false
        if (!real.isZoneAllocated(edge.dest.x, edge.dest.z, edge.dest.level)) return false
        if (edge is TeleportEdge && edge.quest != null) {
            val (name, value) = edge.quest
            val varp = deps.varpTypes[PlaythroughNames.varp(name)] ?: return false
            if (player.vars[varp] < value) return false
        }
        // A charter port the player's quests don't open yet (the game's own CharterQuestGates check).
        if (edge is TransportEdge.Npc && edge.charterTo != null && CharterQuestGates.missingQuest(player, edge.charterTo) != null) {
            return false
        }
        if (edge is TransportEdge.Loc) {
            if (edge.requires != null && !edge.usableWith(heldItems())) return false
            for ((level, skill) in edge.skills) {
                val type = deps.statTypes.values.firstOrNull { it.internalName == skill } ?: continue
                if (player.statBase(type) < level) return false
            }
        }
        return true
    }

    /** Walks [path] (a plan from the player's tile) hop by hop; false when the walk stopped short. */
    private fun followWalk(path: List<CoordGrid>): Boolean {
        var i = 0
        while (i < path.lastIndex) {
            val door = (i until path.lastIndex).firstOrNull { crossing(path[it], path[it + 1]) }
            val end = door ?: path.lastIndex
            var j = i
            while (j < end) {
                val next = minOf(j + HOP, end)
                if (!walkHop(path[next])) return false
                j = next
            }
            i = end
            if (door != null) {
                if (!openDoor(path[door], path[door + 1])) return false
                if (player.coords != path[door + 1] && !walkHop(path[door + 1])) return false
                i = door + 1
            }
        }
        return true
    }

    private fun crossing(a: CoordGrid, b: CoordGrid): Boolean =
        !realSteps.canTravel(a.level, a.x, a.z, b.x - a.x, b.z - a.z)

    /** One client click to [dest]; true once the player stands on it. */
    private fun walkHop(dest: CoordGrid): Boolean {
        if (player.coords == dest) return true
        settle()
        with(scope) { player.moveGameClick(dest, RUN_KEY) }
        var still = 0
        var last = player.coords
        val budget = 4 * player.coords.chebyshevDistance(dest) + 12
        repeat(budget) {
            scope.advance()
            ticks++
            val now = player.coords
            if (now == dest) return true
            if (now == last && player.routeDestination.isEmpty()) {
                if (++still >= 2) return false
            } else {
                still = 0
            }
            last = now
        }
        return player.coords == dest
    }

    /* Doors */

    private fun tileKey(x: Int, z: Int): Int = (x shl 14) or z

    private fun isDoor(x: Int, z: Int, level: Int): Boolean {
        if (tileKey(x, z) in blockedDoors) return false
        val zone = ZoneKey.fromAbsolute(x, z, level)
        val doors =
            doorCache.getOrPut(zone.packed) {
                mapLocs.findAll(zone)
                    .filter { it.shapeId in WALL_SHAPES && doorSlot(it) > 0 }
                    .map { tileKey(it.coords.x, it.coords.z) }
                    .toHashSet()
            }
        return tileKey(x, z) in doors
    }

    /**
     * Whether a closed diagonal door (shape 9) fills this tile. Unlike a straight door, which only
     * blocks an edge, it blocks the whole tile until it swings off it (the Wizards' Tower staircase
     * room has no other way in), so the planner may step onto it, at a door's cost.
     */
    private fun isDiagonalDoor(x: Int, z: Int, level: Int): Boolean {
        if (tileKey(x, z) in blockedDoors) return false
        if ((real[x, z, level] and CollisionFlag.BLOCK_WALK) != 0) return false
        val zone = ZoneKey.fromAbsolute(x, z, level)
        val doors =
            diagonalDoorCache.getOrPut(zone.packed) {
                mapLocs.findAll(zone)
                    .filter { it.shapeId == DIAGONAL_WALL && doorSlot(it) > 0 }
                    .map { tileKey(it.coords.x, it.coords.z) }
                    .toHashSet()
            }
        return tileKey(x, z) in doors
    }

    private fun doorSlot(loc: LocInfo): Int {
        val type = scope.locTypes.types[loc.id] ?: return 0
        val index = type.op.indexOfFirst { op -> op != null && DOOR_OPS.any { it.equals(op, ignoreCase = true) } }
        return index + 1
    }

    private fun openDoor(a: CoordGrid, b: CoordGrid): Boolean {
        val dx = b.x - a.x
        val dz = b.z - a.z
        if (scopeSteps.canTravel(a.level, a.x, a.z, dx, dz)) return true
        val door =
            listOf(a, b).firstNotNullOfOrNull { tile ->
                scope.findLocs(tile).firstOrNull { it.coords == tile && it.shapeId in WALL_SHAPES && doorSlot(it) > 0 }
            }
        if (door == null) {
            blockedDoors += tileKey(a.x, a.z)
            blockedDoors += tileKey(b.x, b.z)
            log("WARN no door loc at $a / $b in the test world; treating it as a wall")
            return false
        }
        val type = scope.locTypes[door]
        val slot = doorSlot(door)
        log("door ${type.internalName ?: type.id} '${type.op[slot - 1]}' at ${door.coords}")
        useLoc(BoundLocInfo(door, type), slot, emptyList())
        if (player.coords == b || scopeSteps.canTravel(a.level, a.x, a.z, dx, dz)) return true
        // An unbound door is opened by the booted server's DoorFallback (a global interceptor
        // holding the booted world's loc repo): copy what it did into the test world.
        if ((mirrorRealLocs(a) or mirrorRealLocs(b)) && scopeSteps.canTravel(a.level, a.x, a.z, dx, dz)) {
            log("WARN door at ${door.coords} opened in the booted world (DoorFallback); mirrored")
            return true
        }
        blockedDoors += tileKey(a.x, a.z)
        blockedDoors += tileKey(b.x, b.z)
        log("WARN door at ${door.coords} did not open; re-routing without it")
        return false
    }

    /** Makes the test world's wall locs on [tile] match the real map's; true if any changed. */
    private fun mirrorRealLocs(tile: CoordGrid): Boolean {
        val realWalls = mapLocs.findAll(ZoneKey.from(tile)).filter { it.coords == tile && it.shapeId in WALL_SHAPES }.toList()
        val testWalls = scope.findLocs(tile).filter { it.coords == tile && it.shapeId in WALL_SHAPES }.toList()
        val realIds = realWalls.map { it.id to it.shapeId }.toSet()
        val testIds = testWalls.map { it.id to it.shapeId }.toSet()
        if (realIds == testIds) return false
        testWalls.forEach { scope.locDel(it) }
        for (loc in realWalls) {
            val type = scope.locTypes.types[loc.id] ?: continue
            scope.placeMapLoc(loc.coords, type, loc.shape, loc.angle)
        }
        return true
    }

    /* Planning */

    /** [edges]: index i -> the transport taking tiles[i] to tiles[i + 1]. */
    class Plan(val tiles: List<CoordGrid>, val approx: Boolean, val edges: Map<Int, TransportEdge>)

    /**
     * What the last [plan] search saw, appended to a NO_ROUTE line (diagnostics only: nothing reads
     * it to decide anything). [nearest] is the expanded tile closest to the goal (the goal's level
     * first), [blocked] the first step from it toward the goal that is not passable.
     */
    class SearchStats(
        val expanded: Int,
        val capHit: Boolean,
        val nearest: CoordGrid?,
        val nearestDistance: Int,
        val blocked: String?,
    ) {
        fun describe(): String =
            " [SEARCH expanded=$expanded cap=${if (capHit) "yes" else "no"} nearest=${nearest ?: "none"} " +
                "d=${if (nearest == null) "-" else nearestDistance} blocked=${blocked ?: "-"}]"
    }

    private var lastSearch: SearchStats? = null

    /**
     * Bounded A* from [from] over walking steps and (with [transports]) the [TransportGraph]'s
     * edges, to a tile [goal] accepts (or, failing that, one within [NEAR] on its level).
     */
    private fun plan(from: CoordGrid, goal: StrictGoal, transports: Boolean): Plan? {
        val tl = goal.target.level
        val tx = goal.target.x
        val tz = goal.target.z
        val g = HashMap<Int, Int>()
        val parent = HashMap<Int, Int>()
        val via = HashMap<Int, TransportEdge>()
        val open = PriorityQueue<Long>()
        val startKey = TransportGraph.key(from)
        g[startKey] = 0
        open += startKey.toLong() and MASK
        var near: Int? = null
        var nearDistance = Int.MAX_VALUE
        var expanded = 0
        var found: Int? = null
        var seenKey: Int? = null
        var seenScore = Int.MAX_VALUE
        lastSearch = null
        val maxNodes = PlaythroughMode.strictMaxNodes
        val edges = if (transports) graph.byOrigin else emptyMap()
        while (open.isNotEmpty() && expanded < maxNodes) {
            val entry = open.poll()
            val key = (entry and MASK).toInt()
            val level = key ushr 28
            val x = (key ushr 14) and 0x3FFF
            val z = key and 0x3FFF
            val cost = g[key] ?: continue
            val f = (entry ushr 32).toInt()
            if (f > cost + heuristic(x, z, tx, tz)) continue
            expanded++
            // Diagnostics: the expanded tile nearest the goal (another level counts far).
            val score = goal.distance(x, z) + if (level == tl) 0 else WRONG_LEVEL_PENALTY
            if (score < seenScore) {
                seenScore = score
                seenKey = key
            }
            if (level == tl && goal.reached(real, x, z, level)) {
                found = key
                break
            }
            if (level == tl) {
                val d = goal.distance(x, z)
                if (d in 1..NEAR && d < nearDistance && walkable(x, z, level)) {
                    near = key
                    nearDistance = d
                }
            }
            fun relax(nk: Int, ng: Int, edge: TransportEdge?) {
                val old = g[nk]
                if (old != null && old <= ng) return
                g[nk] = ng
                parent[nk] = key
                if (edge != null) via[nk] = edge else via.remove(nk)
                val nx = (nk ushr 14) and 0x3FFF
                val nz = nk and 0x3FFF
                open += ((ng + heuristic(nx, nz, tx, tz)).toLong() shl 32) or (nk.toLong() and MASK)
            }
            for ((dx, dz) in DIRECTIONS) {
                val step = stepCost(level, x, z, dx, dz)
                if (step < 0) continue
                relax(TransportGraph.key(x + dx, z + dz, level), cost + step, null)
            }
            edges[key]?.forEach { edge -> if (edgeUsable(edge)) relax(TransportGraph.key(edge.dest), cost + edge.cost, edge) }
            // Long legs: a teleport a real player would use, from where the walk starts.
            if (transports && PlaythroughMode.walkTeleports && key == startKey && longLeg(from, goal.target) && walkTeleports < MAX_TELEPORTS) {
                for (edge in graph.teleports) if (edgeUsable(edge)) relax(TransportGraph.key(edge.dest), cost + edge.cost, edge)
            }
        }
        val end = found ?: near
        if (end == null) {
            lastSearch = searchStats(seenKey, expanded, open.isNotEmpty() && expanded >= maxNodes, goal)
            return null
        }
        val keys = ArrayList<Int>()
        var at: Int? = end
        while (at != null) {
            keys += at
            at = parent[at]
        }
        keys.reverse()
        val tiles = keys.map { CoordGrid((it ushr 14) and 0x3FFF, it and 0x3FFF, it ushr 28) }
        val used = HashMap<Int, TransportEdge>()
        for (i in 1 until keys.size) via[keys[i]]?.let { used[i - 1] = it }
        return Plan(tiles, approx = found == null, edges = used)
    }

    private fun searchStats(seen: Int?, expanded: Int, capHit: Boolean, goal: StrictGoal): SearchStats {
        if (seen == null) return SearchStats(expanded, capHit, null, 0, null)
        val x = (seen ushr 14) and 0x3FFF
        val z = seen and 0x3FFF
        val level = seen ushr 28
        val nearest = CoordGrid(x, z, level)
        val sx = Integer.signum(goal.target.x - x)
        val sz = Integer.signum(goal.target.z - z)
        var blocked: String? = null
        for ((dx, dz) in listOf(sx to sz, sx to 0, 0 to sz)) {
            if (dx == 0 && dz == 0) continue
            if (stepCost(level, x, z, dx, dz) >= 0) continue
            val kind =
                when {
                    !real.isZoneAllocated(x + dx, z + dz, level) -> "unloaded"
                    !walkable(x + dx, z + dz, level) -> "blocked-tile"
                    else -> "wall"
                }
            blocked = "$dx,$dz:$kind"
            break
        }
        if (level != goal.target.level) blocked = "level:${level}->${goal.target.level}"
        return SearchStats(expanded, capHit, nearest, goal.distance(x, z), blocked)
    }

    /** Far enough (or on another level / underground) that a teleport may beat walking. */
    private fun longLeg(from: CoordGrid, to: CoordGrid): Boolean =
        from.level != to.level || (from.z >= UNDERGROUND_Z) != (to.z >= UNDERGROUND_Z) ||
            max(abs(from.x - to.x), abs(from.z - to.z)) > LONG_LEG

    /** The underground (z >= 6400) folded onto the surface above it, for the heuristic. */
    private fun fold(z: Int): Int = if (z >= UNDERGROUND_Z) z - UNDERGROUND_Z else z

    /**
     * A lower bound under both readings of z: walking ([z] - [tz] as it is) or by a way between the
     * underground and the surface above it (both folded). The folded one alone overestimates inside an
     * area that spans z 6400, as the Lassar undercity does (z ~6353-6440): there a tile at 6435 folds to
     * 35 while a goal at 6390 stays, h ~6355 for a true ~45, and the search ran to its cap
     * (rsmod-backlog#1704).
     */
    private fun heuristic(x: Int, z: Int, tx: Int, tz: Int): Int =
        max(abs(x - tx), min(abs(z - tz), abs(fold(z) - fold(tz))))

    private fun walkable(x: Int, z: Int, level: Int): Boolean =
        real.isZoneAllocated(x, z, level) &&
            (real[x, z, level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK)) == 0

    /** -1: blocked; 1: a plain step; [DOOR_COST]: through a closed door. */
    private fun stepCost(level: Int, x: Int, z: Int, dx: Int, dz: Int): Int {
        if (!real.isZoneAllocated(x + dx, z + dz, level)) return -1
        if (realSteps.canTravel(level, x, z, dx, dz)) return 1
        if (dx != 0 && dz != 0) return -1
        if (isDiagonalDoor(x + dx, z + dz, level)) return DOOR_COST
        if (!walkable(x + dx, z + dz, level)) return -1
        return if (isDoor(x, z, level) || isDoor(x + dx, z + dz, level)) DOOR_COST else -1
    }

    /* Transports */

    private enum class Dir {
        Up,
        Down,
        Any,
    }

    private class Transport(val loc: LocInfo, val slot: Int, val label: String, val dir: Dir, val score: Int)

    /**
     * Uses the best untried ladder / stairs / cave loc reachable from here (one whose op goes the
     * way the target is, nearest it); true if it moved the player.
     */
    private fun transportHop(goal: StrictGoal, tried: MutableSet<Long>): Boolean {
        val here = player.coords
        val want = wantedDir(here, goal.target)
        val reach = reachable(here)
        val zones = HashSet<Int>()
        for (key in reach) zones += ZoneKey.fromAbsolute(key ushr 14, key and 0x3FFF, here.level).packed
        val candidates = ArrayList<Transport>()
        for (zone in zones) {
            for (loc in mapLocs.findAll(ZoneKey(zone))) {
                if (locKey(loc) in tried) continue
                val type = scope.locTypes.types[loc.id] ?: continue
                val index = type.op.indexOfFirst { op -> op != null && TRANSPORT_OPS.any { it.equals(op, ignoreCase = true) } }
                if (index < 0) continue
                if (loc.shapeId in WALL_SHAPES && doorSlot(loc) > 0) continue
                val label = type.op[index]!!
                val dir = labelDir(label)
                if (want != Dir.Any && dir != Dir.Any && dir != want) continue
                val ring = ringTiles(loc, type.width, type.length)
                if (ring.none { tileKey(it.x, it.z) in reach }) continue
                val score = mappedDistance(loc.coords, goal.target) + here.chebyshevDistance(loc.coords) / 4
                candidates += Transport(loc, index + 1, label, dir, score)
            }
        }
        val best = candidates.minByOrNull { it.score } ?: return false
        tried += locKey(best.loc)
        val type = scope.locTypes.types[best.loc.id]!!
        log("transport: ${type.internalName ?: type.id} '${best.label}' at ${best.loc.coords} toward ${goal.desc}")
        val bound = BoundLocInfo(best.loc, type)
        walkTo(
            StrictGoal(
                bound.coords, bound.width, bound.length, bound.shapeId, bound.angleId, bound.forceApproachFlags,
                desc = "${type.internalName} at ${bound.coords}",
            ),
            transports = false,
        )
        val before = player.coords
        val prefer = when (want) {
            Dir.Up -> listOf("Climb-up", "Climb up", "Go-up", "Up")
            Dir.Down -> listOf("Climb-down", "Climb down", "Go-down", "Down")
            Dir.Any -> emptyList()
        }
        val beforeTicks = ticks
        useLoc(bound, best.slot, prefer)
        ticks = beforeTicks + TRANSPORT_TICKS
        val after = player.coords
        val moved = after.level != before.level || after.chebyshevDistance(before) > 3
        if (!moved) {
            log("WARN transport ${type.internalName} at ${best.loc.coords} did not move the player")
            return true
        }
        transportsUsed++
        loadAround(after, CORRIDOR)
        // Don't take the way straight back.
        for (zone in listOf(after)) {
            for (loc in mapLocs.findAll(ZoneKey.from(zone))) {
                if (loc.coords.chebyshevDistance(after) <= 4) tried += locKey(loc)
            }
        }
        log("transport: $before -> $after")
        return true
    }

    private fun locKey(loc: LocInfo): Long = (loc.coords.packed.toLong() shl 20) xor loc.id.toLong()

    private fun ringTiles(loc: LocInfo, width: Int, length: Int): List<CoordGrid> {
        val w = if (loc.angleId % 2 == 1) length else width
        val l = if (loc.angleId % 2 == 1) width else length
        val out = ArrayList<CoordGrid>()
        for (x in -1..w) for (z in -1..l) out += loc.coords.translate(x, z)
        return out
    }

    /**
     * True if, walking from [from] without opening a door (within [START_RADIUS]), the player can
     * stand on [target] or next to it with no wall between (the engine's npc reach, shape -2): a
     * start tile that isn't boxed in or across a wall from the quest's first target.
     */
    fun reachesOnFoot(from: CoordGrid, target: CoordGrid): Boolean {
        val goal = StrictGoal(target, shape = -2)
        val seen = HashSet<Int>()
        val queue = ArrayDeque<Int>()
        val start = tileKey(from.x, from.z)
        seen += start
        queue += start
        while (queue.isNotEmpty() && seen.size < START_TILES) {
            val key = queue.removeFirst()
            val x = key ushr 14
            val z = key and 0x3FFF
            if ((x == target.x && z == target.z) || goal.reached(real, x, z, from.level)) return true
            for ((dx, dz) in DIRECTIONS) {
                if (abs(x + dx - from.x) > START_RADIUS || abs(z + dz - from.z) > START_RADIUS) continue
                val nk = tileKey(x + dx, z + dz)
                if (nk in seen || !real.isZoneAllocated(x + dx, z + dz, from.level)) continue
                if (!realSteps.canTravel(from.level, x, z, dx, dz)) continue
                seen += nk
                queue += nk
            }
        }
        return false
    }

    /** Tiles walkable from [from] on its level (doors open), within [REACH_RADIUS] / [REACH_TILES]. */
    private fun reachable(from: CoordGrid): Set<Int> {
        val seen = HashSet<Int>()
        val queue = ArrayDeque<Int>()
        val start = tileKey(from.x, from.z)
        seen += start
        queue += start
        while (queue.isNotEmpty() && seen.size < REACH_TILES) {
            val key = queue.removeFirst()
            val x = key ushr 14
            val z = key and 0x3FFF
            for ((dx, dz) in DIRECTIONS) {
                if (abs(x + dx - from.x) > REACH_RADIUS || abs(z + dz - from.z) > REACH_RADIUS) continue
                val nk = tileKey(x + dx, z + dz)
                if (nk in seen) continue
                if (stepCost(from.level, x, z, dx, dz) < 0) continue
                seen += nk
                queue += nk
            }
        }
        return seen
    }

    private fun wantedDir(here: CoordGrid, target: CoordGrid): Dir {
        val hereUnder = here.z >= UNDERGROUND_Z
        val targetUnder = target.z >= UNDERGROUND_Z
        return when {
            targetUnder && !hereUnder -> Dir.Down
            !targetUnder && hereUnder -> Dir.Up
            target.level > here.level -> Dir.Up
            target.level < here.level -> Dir.Down
            else -> Dir.Any
        }
    }

    private fun labelDir(label: String): Dir {
        val l = label.lowercase()
        return when {
            "up" in l || "ascend" in l || l == "exit" || l == "leave" -> Dir.Up
            "down" in l || "descend" in l || "into" in l || l == "enter" -> Dir.Down
            else -> Dir.Any
        }
    }

    /** Distance with the underground (z >= 6400) folded onto the surface above it. */
    private fun mappedDistance(a: CoordGrid, b: CoordGrid): Int {
        fun mz(z: Int) = if (z >= UNDERGROUND_Z) z - UNDERGROUND_Z else z
        return max(abs(a.x - b.x), abs(mz(a.z) - mz(b.z))) + abs(a.level - b.level) * 8
    }

    companion object {
        const val HOP = 16
        const val CORRIDOR = 16
        const val NEAR = 2
        const val MAX_NODES = 300_000
        const val WRONG_LEVEL_PENALTY = 100_000
        const val MAX_REPLANS = 6
        const val MAX_TRANSPORTS = 8
        const val MAX_GRAPH_HOPS = 16
        const val MAX_TELEPORTS = 2
        const val MAX_SLIPS = 3
        /** Words of a game refusal that names a requirement ("You need an Agility level of 15"). */
        val GATE_WORDS = listOf("You need", "You'll need", "you must", "level of", "requires", "can't go that way", "not allowed")
        const val LONG_LEG = 48
        const val EDGE_RADIUS = 6
        val UP_LABELS = listOf("Climb-up", "Climb up", "Go-up", "Up")
        val DOWN_LABELS = listOf("Climb-down", "Climb down", "Go-down", "Down")
        const val WALK_TICK_BUDGET = 3_000
        const val TRANSPORT_TICKS = 3
        const val SETTLE_MAX = 20
        const val DOOR_COST = 4
        const val REACH_RADIUS = 96
        const val REACH_TILES = 60_000
        const val START_RADIUS = 12
        const val START_TILES = 2_000
        const val UNDERGROUND_Z = 6400
        /** MoveGameClick key combination 1: ctrl-click (run). */
        const val RUN_KEY = 1
        const val MASK = 0xFFFFFFFFL
        val OCCUPANCY = CollisionFlag.BLOCK_NPCS or CollisionFlag.BLOCK_PLAYERS
        const val DIAGONAL_WALL = 9
        val WALL_SHAPES = setOf(0, 1, 2, 3, DIAGONAL_WALL)
        val DIRECTIONS =
            listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1, 1 to 1, 1 to -1, -1 to 1, -1 to -1)
        val DOOR_OPS = listOf("Open", "Walk-through", "Go-through", "Pass-through", "Push", "Pass")
        val TRANSPORT_OPS =
            listOf(
                "Climb-up", "Climb-down", "Climb", "Climb up", "Climb down", "Go-up", "Go-down",
                "Walk-up", "Walk-down", "Enter", "Exit", "Leave", "Climb-into", "Climb-through",
                "Squeeze-through", "Crawl-through", "Jump-down", "Descend", "Ascend", "Go-through",
                "Walk-into", "Climb-over", "Cross",
            )
    }
}

/**
 * Test-scoped listener for the gameplay-problems lines (GameplayLog's NOTHING / UNHANDLED,
 * PlayerInteractionProcessor's REACH_REFUSED, NoopDetector's NOOP, Player/NpcScriptErrors'
 * SCRIPT_ERROR): a logback appender on ROOT and on the `gameplay` logger (forced to INFO while
 * installed, its console output off), filtering on the line's kind prefix. No log files are read.
 */
internal object StrictProblems {
    val KINDS = listOf("REACH_REFUSED", "NOTHING", "NOOP", "UNHANDLED", "SCRIPT_ERROR")

    val lines: MutableList<String> = CopyOnWriteArrayList()

    private const val ROOT = "ROOT"

    private var appender: AppenderBase<ILoggingEvent>? = null
    private var savedLevel: Level? = null
    private var savedAdditive = true

    /** True if the appender is listening (logback is the slf4j binding). */
    fun install(): Boolean {
        if (appender != null) return true
        return runCatching {
            val ctx = LoggerFactory.getILoggerFactory() as LoggerContext
            val app =
                object : AppenderBase<ILoggingEvent>() {
                    override fun append(event: ILoggingEvent) {
                        val text = event.formattedMessage ?: return
                        if (KINDS.any { text.startsWith(it) }) lines += text.lineSequence().first()
                    }
                }
            app.context = ctx
            app.name = "strict-problems"
            app.start()
            ctx.getLogger(ROOT).addAppender(app)
            val gameplay = ctx.getLogger("gameplay")
            savedLevel = gameplay.level
            savedAdditive = gameplay.isAdditive
            gameplay.level = Level.INFO
            gameplay.isAdditive = false
            gameplay.addAppender(app)
            for (name in listOf("CantReach", "org.rsmod.api.game.process")) {
                val logger = ctx.getLogger(name)
                if (logger.level == null || !logger.isWarnEnabled) logger.level = Level.WARN
            }
            appender = app
            true
        }.getOrDefault(false)
    }

    fun uninstall() {
        val app = appender ?: return
        runCatching {
            val ctx = LoggerFactory.getILoggerFactory() as LoggerContext
            ctx.getLogger(ROOT).detachAppender(app)
            val gameplay = ctx.getLogger("gameplay")
            gameplay.detachAppender(app)
            gameplay.level = savedLevel
            gameplay.isAdditive = savedAdditive
            app.stop()
        }
        appender = null
    }

    val installed: Boolean
        get() = appender != null

    /**
     * REACH_REFUSED and NOOP are logged once per target per JVM: clear those sets so a target an
     * earlier quest already hit is reported again (reflection, test-only).
     */
    fun clearDedupe() {
        clearSet("org.rsmod.api.game.process.player.PlayerInteractionProcessorKt", "reachRefused")
        clearSet("org.rsmod.api.game.process.player.NoopDetector", "reported")
    }

    private fun clearSet(className: String, field: String) {
        runCatching {
            val f = Class.forName(className).getDeclaredField(field)
            f.isAccessible = true
            (f.get(null) as? MutableCollection<*>)?.clear()
        }
    }

    /** The failure class of a problem line (UNHANDLED resume-without-dialog is the runner's own). */
    fun kind(line: String): String {
        val kind = KINDS.firstOrNull { line.startsWith(it) } ?: "PROBLEM"
        return if (kind == "UNHANDLED" && "resume-without-dialog" in line) "UNHANDLED_RESUME" else kind
    }
}
