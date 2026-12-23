package org.rsmod.content.generic.locs.transports

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag
import org.rsmod.routefinder.reach.ReachStrategy

/**
 * The Stranglewood rowboat rows of `loc_transports_hand.tsv` (the Wiki's one way to Vardorvis), on the booted
 * server's real map (a test scope's own collision starts empty): both landings are walkable, and from the
 * Stranglewood landing a player walks to Vardorvis's rocks (bosses specs/vardorvis.toml: entered from the west,
 * left to 1117,3428) and back from there to the rowboat out.
 */
@Execution(ExecutionMode.SAME_THREAD)
class StranglewoodRouteTest {
    @Test
    fun GameTestState.`both rowboat landings are walkable`() = runAdvancedGameTest { advanced ->
        val real = advanced.readOnly.collision
        val rows = rows()
        check(rows.map { it.loc }.toSet() == setOf(BOAT_IN, BOAT_OUT)) { "the rows' locs: ${rows.map { it.loc }}" }
        val bad = rows.filter { !walkable(real, it.dest) }.map { "${it.loc} ${it.origin} -> ${it.dest}" }
        check(bad.isEmpty()) { "Landings blocked or unloaded:\n" + bad.joinToString("\n") }
        // Each origin is a tile the player stands on to board, next to its boat.
        val origins = rows.filter { !walkable(real, it.origin) }.map { "${it.loc} ${it.origin}" }
        check(origins.isEmpty()) { "Origins blocked or unloaded:\n" + origins.joinToString("\n") }
    }

    @Test
    fun GameTestState.`from the stranglewood landing a player walks to vardorvis's rocks and back to the boat`() =
        runAdvancedGameTest { advanced ->
            // A wide search: the way from the landing to his rocks is the long way round
            // (Wiki, Vardorvis Strategies: "running the long way to the ritual site"), past a 128-tile square's reach
            // (CI 51199504601: stuck at 1158,3428 with the rocks 41 tiles west, walled off nearer).
            val routes = RouteFinding(advanced.readOnly.collision, searchMapSize = WIDE, ringBufferSize = WIDE * WIDE)
            val landing = rows().first { it.loc == BOAT_IN }.dest
            val there = walk(routes, landing, ROCKS_WEST)
            check(there.reached) {
                "landing $landing to the rocks' west side $ROCKS_WEST: stopped at ${there.end}; legs ${there.legs}; " +
                    reach(advanced.readOnly.collision, landing, ROCKS_WEST)
            }
            direct(routes, EXIT_LAND, rows().first { it.loc == BOAT_OUT }.origin)?.let { error("exit land to the rowboat out: $it") }
        }

    /**
     * The whole visit on the real map, each leg a route or the game's reach check: the boat landing walks to the rocks'
     * west tile, which reaches the rocks (Climb-over in lands at the spec's entry land, walkable, inside the ring); the
     * entry land reaches the inside rocks, the way out (a stand-in: the real ones are walled off from inside; Climb-over out lands at the exit land); the exit land, also the safe_logout
     * tile, reaches the rocks again and walks to his tablet at its real place (a route that ends at the tablet's reach,
     * no fallback), and walks to the rowboat out. The printed route is the landing's way to the rocks.
     */
    @Test
    fun GameTestState.`the whole visit to vardorvis works on the real map`() =
        runAdvancedGameTest { advanced ->
            val real = advanced.readOnly.collision
            val registry = advanced.readOnly.locRegistry
            val routes = RouteFinding(real, searchMapSize = WIDE, ringBufferSize = WIDE * WIDE)
            fun placed(at: CoordGrid): BoundLocInfo {
                val loc = registry.findAll(ZoneKey.from(at)).firstOrNull { it.coords == at && it.layer == CENTREPIECE_LAYER }
                    ?: error("no loc at $at: ${registry.findAll(ZoneKey.from(at)).filter { it.coords == at }.map { it.id }.toList()}")
                return BoundLocInfo(loc, checkNotNull(cacheTypes.locs[loc.id]))
            }
            val rocks = placed(ROCKS)
            val tablet = placed(TABLET)
            val landing = rows().first { it.loc == BOAT_IN }.dest
            val there = walk(routes, landing, ROCKS_WEST)
            check(there.reached) { "landing $landing to $ROCKS_WEST: stopped at ${there.end}; legs ${there.legs}" }
            println("Stranglewood landing $landing to the rocks' west tile $ROCKS_WEST: ${there.legs}")
            check(reaches(real, ROCKS_WEST, rocks)) { "the rocks' west tile $ROCKS_WEST doesn't reach the rocks (${rocks.id} at $ROCKS)" }
            check(walkable(real, ENTRY_LAND)) { "Climb-over in lands on $ENTRY_LAND: blocked" }
            // Out: the inside rocks (specs/vardorvis.toml stand_ins, placed by the boss arena, not on this map's registry):
            // the real rocks are walled off from inside (walls 85 at 1119,3427-3428, CI 51204600519).
            check(!reaches(real, ENTRY_LAND, rocks)) { "the real rocks reach from inside now: the inside stand-in can go" }
            check(reachesTile(real, ENTRY_LAND, INSIDE_ROCKS)) { "from inside ($ENTRY_LAND) the inside rocks at $INSIDE_ROCKS are out of reach: no way out" }
            check(walkable(real, INSIDE_ROCKS)) { "the inside rocks' tile $INSIDE_ROCKS is blocked on the map" }
            check(walkable(real, EXIT_LAND)) { "Climb-over out lands on $EXIT_LAND: blocked" }
            check(reaches(real, EXIT_LAND, rocks)) { "from the exit land $EXIT_LAND the rocks are out of reach: no way back in" }
            val toTablet =
                routes.findRoute(
                    level = EXIT_LAND.level, srcX = EXIT_LAND.x, srcZ = EXIT_LAND.z, destX = tablet.coords.x, destZ = tablet.coords.z,
                    destWidth = tablet.width, destLength = tablet.length, locAngle = tablet.angleId, locShape = tablet.shapeId,
                    blockAccessFlags = tablet.forceApproachFlags, moveNear = false, maxWaypoints = 400,
                )
            check(toTablet.success && !toTablet.alternative) {
                "from $EXIT_LAND no route to his tablet (${tablet.id} at ${tablet.coords}, ${tablet.width}x${tablet.length}): " +
                    "success=${toTablet.success} alternative=${toTablet.alternative} ${toTablet.waypoints.toList()}"
            }
            val end = toTablet.waypoints.lastOrNull()?.let { CoordGrid(it.x, it.z, EXIT_LAND.level) } ?: EXIT_LAND
            check(reaches(real, end, tablet)) { "the route to his tablet ends at $end, out of its reach" }
            direct(routes, EXIT_LAND, rows().first { it.loc == BOAT_OUT }.origin)?.let { error("exit land and safe_logout to the rowboat out: $it") }
        }

    private fun reaches(map: CollisionFlagMap, from: CoordGrid, loc: BoundLocInfo): Boolean =
        ReachStrategy.reached(
            flags = map,
            level = from.level,
            srcX = from.x,
            srcZ = from.z,
            destX = loc.coords.x,
            destZ = loc.coords.z,
            destWidth = loc.width,
            destLength = loc.length,
            srcSize = 1,
            locAngle = loc.angleId,
            locShape = loc.shapeId,
            blockAccessFlags = loc.forceApproachFlags,
        )

    /** A 1x1 centrepiece at [at] (the inside rocks), by the game's reach check. */
    private fun reachesTile(map: CollisionFlagMap, from: CoordGrid, at: CoordGrid): Boolean =
        ReachStrategy.reached(
            flags = map, level = from.level, srcX = from.x, srcZ = from.z, destX = at.x, destZ = at.z,
            destWidth = 1, destLength = 1, srcSize = 1, locAngle = 0, locShape = CENTREPIECE_SHAPE, blockAccessFlags = 0,
        )

    /**
     * One route search from [from] to the walkable tile [to] (the search square, [WIDE], covers both), no fallback: null
     * if it gets there, else what happened. The way back is the way in reversed, which the legs walk found (CI 51204600519:
     * the legs, aimed straight at the boat, stopped in a dead end at 1136,3443).
     */
    private fun direct(routes: RouteFinding, from: CoordGrid, to: CoordGrid): String? {
        val route = routes.findRoute(level = from.level, srcX = from.x, srcZ = from.z, destX = to.x, destZ = to.z, moveNear = false, maxWaypoints = 400)
        val end = route.waypoints.lastOrNull()?.let { CoordGrid(it.x, it.z, from.level) } ?: from
        println("Stranglewood route $from -> $to: success=${route.success} ${route.waypoints.map { "${it.x},${it.z}" }}")
        return if (route.success && !route.alternative && end == to) null
        else "$from -> $to: success=${route.success} alternative=${route.alternative} end $end"
    }

    private data class Walk(val reached: Boolean, val end: CoordGrid, val legs: List<String>)

    /**
     * Walks [from] to next to [to] in legs (one route search covers a 128-tile square around its start, so each leg
     * aims at most [LEGS] tiles each way): each leg goes as near as it can; a leg that gets no nearer stops the walk.
     */
    private fun walk(routes: RouteFinding, from: CoordGrid, to: CoordGrid): Walk {
        var at = from
        val legs = ArrayList<String>()
        repeat(MAX_LEGS) {
            if (dist(at, to) <= 1) return Walk(true, at, legs)
            // A leg aimed at a walled-off tile with nothing reachable near it fails (moveNear looks only round the
            // destination, CI 51197942258: the first 60-tile leg): shorter legs aim nearer.
            var next: CoordGrid? = null
            for (leg in LEGS) {
                val dest = CoordGrid(at.x + (to.x - at.x).coerceIn(-leg, leg), at.z + (to.z - at.z).coerceIn(-leg, leg), at.level)
                val route = routes.findRoute(level = at.level, srcX = at.x, srcZ = at.z, destX = dest.x, destZ = dest.z, moveNear = true, maxWaypoints = 400)
                val end = route.waypoints.lastOrNull()?.let { CoordGrid(it.x, it.z, at.level) } ?: at
                val nearer = route.success && dist(end, to) < dist(at, to)
                legs += "$leg->$dest ${if (route.success) "ok" else "fail"} ${route.waypoints.size}wp end $end"
                if (nearer) {
                    next = end
                    break
                }
            }
            at = next ?: return Walk(false, at, legs)
        }
        return Walk(dist(at, to) <= 1, at, legs)
    }

    /**
     * For a failure: the open tiles reachable from [from] (4-way, walls ignored: a rough fill of the real map within
     * [FILL] tiles), how many, their box and the one nearest [to].
     */
    private fun reach(map: CollisionFlagMap, from: CoordGrid, to: CoordGrid): String {
        val seen = HashSet<CoordGrid>()
        val queue = ArrayDeque<CoordGrid>()
        if (walkable(map, from)) queue += from.also { seen += it }
        while (queue.isNotEmpty() && seen.size < FILL_MAX) {
            val c = queue.removeFirst()
            for ((dx, dz) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)) {
                val n = c.translate(dx, dz)
                if (dist(n, from) > FILL || n in seen || !walkable(map, n)) continue
                seen += n
                queue += n
            }
        }
        if (seen.isEmpty()) return "the landing itself isn't walkable"
        val near = seen.minBy { dist(it, to) }
        return "fill ${seen.size} tiles, x ${seen.minOf { it.x }}..${seen.maxOf { it.x }}, z ${seen.minOf { it.z }}..${seen.maxOf { it.z }}, " +
            "nearest to $to: $near (${dist(near, to)} away)"
    }

    private fun dist(a: CoordGrid, b: CoordGrid): Int = maxOf(kotlin.math.abs(a.x - b.x), kotlin.math.abs(a.z - b.z))

    private fun walkable(map: CollisionFlagMap, c: CoordGrid): Boolean =
        map.isZoneAllocated(c.x, c.z, c.level) && map[c.x, c.z, c.level] and BLOCKING == 0

    private data class Row(val loc: Int, val origin: CoordGrid, val dest: CoordGrid)

    private fun rows(): List<Row> {
        val text =
            checkNotNull(javaClass.classLoader.getResourceAsStream(HAND)) { "$HAND not found" }
                .bufferedReader()
                .use { it.readText() }
        return text.lines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.split('\t') }
            .filter { it.getOrNull(10).orEmpty().startsWith("dt2_stranglewood_boat") }
            .map { p ->
                val n = p.subList(2, 8).map(String::toInt)
                Row(p[0].toInt(), CoordGrid(n[0], n[1], n[2]), CoordGrid(n[3], n[4], n[5]))
            }
            .also { check(it.size == 4) { "${it.size} Stranglewood rowboat rows, not 4" } }
    }

    private companion object {
        const val HAND = "org/rsmod/content/generic/locs/transports/loc_transports_hand.tsv"
        /** loc.sym: dt2_stranglewood_boat_vis (Kebos side) and dt2_stranglewood_boat_out (Stranglewood side). */
        const val BOAT_IN = 48721
        const val BOAT_OUT = 48720
        /** West of Vardorvis's rocks (dt2_stranglewood_boss_entry at 1118,3428), where Climb-over starts (SP 1117,3428). */
        val ROCKS_WEST = CoordGrid(1117, 3428)
        /** specs/vardorvis.toml exit land (via the rocks). */
        val EXIT_LAND = CoordGrid(1117, 3428)
        /** specs/vardorvis.toml: his rocks (dt2_stranglewood_boss_entry), the entry land, his tablet (2x2). */
        val ROCKS = CoordGrid(1118, 3428)
        val ENTRY_LAND = CoordGrid(1120, 3427)
        /** specs/vardorvis.toml stand_ins: the inside rocks (the way out), south of the entry land. */
        val INSIDE_ROCKS = CoordGrid(1120, 3426)
        /** LocShape.CentrepieceStraight's id. */
        const val CENTREPIECE_SHAPE = 10
        val TABLET = CoordGrid(1116, 3426)
        /** The layer of centrepiece locs (the rocks and the tablet; a multiloc base, ops or not). */
        const val CENTREPIECE_LAYER = 2
        const val MAX_LEGS = 16
        /** Inside one search's 128-tile square, with room; then shorter, for a leg that gets no nearer. */
        val LEGS = listOf(WIDE / 2 - 10, 60, 30, 15, 8)
        /** The test's search square (the game's is 128). */
        const val WIDE = 320
        /** The failure's rough fill: how far from the landing, and at most how many tiles. */
        const val FILL = 120
        const val FILL_MAX = 60_000
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
