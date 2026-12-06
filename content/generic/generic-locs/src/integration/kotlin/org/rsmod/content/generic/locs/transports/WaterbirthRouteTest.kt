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
 * The Waterbirth Island rows of `loc_transports_hand.tsv`, on the booted server's real map (a test
 * scope's own collision starts empty): every landing is a walkable tile, and from the bottom of
 * the central room's iron ladder the ladders chain, by walking and climbing, down to the
 * Kings' ladder of the Dagannoth Kings.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WaterbirthRouteTest {
    @Test
    fun GameTestState.`every Waterbirth landing is walkable`() = runAdvancedGameTest { advanced ->
        val real = advanced.readOnly.collision
        val bad = rows().filter { !walkable(real, it.dest) }.map { "${it.target} ${it.op} ${it.origin} -> ${it.dest}" }
        check(bad.isEmpty()) { "Landings blocked or unloaded:\n" + bad.joinToString("\n") }
    }

    @Test
    fun GameTestState.`the dungeon ladders chain to the Kings' ladder`() = runAdvancedGameTest { advanced ->
        val real = advanced.readOnly.collision
        val routes = RouteFinding(real)
        val rows = rows()
        val seen = HashSet<CoordGrid>()
        val queue = ArrayDeque<CoordGrid>()
        queue += START
        seen += START
        val path = HashMap<CoordGrid, String>()
        while (queue.isNotEmpty()) {
            val at = queue.removeFirst()
            if (reaches(routes, at, KINGS_LADDER)) return@runAdvancedGameTest
            for (row in rows) {
                if (row.origin.level != at.level || row.dest in seen || !reaches(routes, at, row.origin)) continue
                seen += row.dest
                path[row.dest] = "${path[at] ?: ""} > ${row.target}"
                queue += row.dest
            }
        }
        error("No ladder chain from $START to the Kings' ladder $KINGS_LADDER. Reached:\n" + path.values.joinToString("\n"))
    }

    private fun reaches(routes: RouteFinding, from: CoordGrid, loc: CoordGrid): Boolean {
        val route =
            routes.findRoute(
                level = from.level,
                srcX = from.x,
                srcZ = from.z,
                destX = loc.x,
                destZ = loc.z,
                moveNear = true,
                maxWaypoints = 200,
            )
        if (!route.success) return false
        val end = route.waypoints.lastOrNull()?.let { CoordGrid(it.x, it.z, from.level) } ?: from
        return maxOf(kotlin.math.abs(end.x - loc.x), kotlin.math.abs(end.z - loc.z)) <= 1
    }

    private fun walkable(map: CollisionFlagMap, c: CoordGrid): Boolean =
        map.isZoneAllocated(c.x, c.z, c.level) && map[c.x, c.z, c.level] and BLOCKING == 0

    private data class Row(val target: String, val op: String, val origin: CoordGrid, val dest: CoordGrid)

    private fun rows(): List<Row> {
        val text =
            checkNotNull(javaClass.classLoader.getResourceAsStream(HAND)) { "$HAND not found" }
                .bufferedReader()
                .use { it.readText() }
        return text.lines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.split('\t') }
            .filter { it.getOrNull(10).orEmpty().let { t -> t.startsWith("dagexp") || t.startsWith("dagannoth") } }
            .map { p ->
                val n = p.subList(2, 8).map(String::toInt)
                Row(p[10], p[1], CoordGrid(n[0], n[1], n[2]), CoordGrid(n[3], n[4], n[5]))
            }
            .also { check(it.size >= 40) { "only ${it.size} Waterbirth rows" } }
    }

    private companion object {
        const val HAND = "org/rsmod/content/generic/locs/transports/loc_transports_hand.tsv"
        /** Where the central room's iron ladder (Climb-down) lands: the dungeon's first sublevel. */
        val START = CoordGrid(1798, 4407, 3)
        /** The Kings' ladder down to the Dagannoth Kings (dagexp_bossroomladder_down). */
        val KINGS_LADDER = CoordGrid(1911, 4367, 0)
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
