package org.rsmod.content.generic.locs.transports

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The Stranglewood rowboat rows of `loc_transports_hand.tsv` (the Wiki's one way to Vardorvis), on the booted
 * server's real map (a test scope's own collision starts empty): both landings are walkable, and from the
 * Stranglewood landing a player walks to Vardorvis's rocks (bosses specs/vardorvis.toml: entered from the west,
 * left to 1117,3429) and back from there to the rowboat out.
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
            val back = walk(routes, EXIT_LAND, BOAT_OUT_AT)
            check(back.reached) { "exit land $EXIT_LAND to the rowboat out $BOAT_OUT_AT: stopped at ${back.end}; legs ${back.legs}" }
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
        /** The rowboat out's placed tile (Stranglewood side). */
        val BOAT_OUT_AT = CoordGrid(1193, 3453)
        /** West of Vardorvis's rocks (dt2_stranglewood_boss_entry at 1118,3428), where Climb-over starts (SP 1117,3428). */
        val ROCKS_WEST = CoordGrid(1117, 3428)
        /** specs/vardorvis.toml exit land (via the rocks). */
        val EXIT_LAND = CoordGrid(1117, 3429)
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
