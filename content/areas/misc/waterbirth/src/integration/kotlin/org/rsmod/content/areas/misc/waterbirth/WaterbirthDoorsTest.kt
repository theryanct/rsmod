package org.rsmod.content.areas.misc.waterbirth

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * WaterbirthDungeon's fixed tiles on the booted server's real map (a test scope's own collision
 * starts empty): from where the cave entrance lands, every pressure door's two pads are walkable
 * and reachable; the tile each door lets the player through to (and back out to) is walkable;
 * past each door the paths lead up to a door-support; the supports stand on blocked tiles.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WaterbirthDoorsTest {
    @Test
    fun GameTestState.`the pressure doors and supports sit where the script expects`() = runAdvancedGameTest { advanced ->
        val real = advanced.readOnly.collision
        check(real.isZoneAllocated(CAVE_LANDING.x, CAVE_LANDING.z, 0)) { "no real map at $CAVE_LANDING" }
        val routes = RouteFinding(real)
        val bad = ArrayList<String>()
        for (z0 in DOOR_Z) {
            val pads = listOf(CoordGrid(DOOR_X - 1, z0, 0), CoordGrid(DOOR_X - 1, z0 + 2, 0))
            val through = CoordGrid(DOOR_X + 1, z0 + 1, 0)
            val back = CoordGrid(DOOR_X - 2, z0 + 1, 0)
            for (pad in pads) {
                if (!walkable(real, pad)) bad += "door $z0: pad $pad blocked"
                if (reach(routes, CAVE_LANDING, pad) != pad) bad += "door $z0: pad $pad unreachable from the cave"
            }
            if (!walkable(real, through)) bad += "door $z0: through-tile $through blocked"
            if (!walkable(real, back)) bad += "door $z0: back-out tile $back blocked"
            val near = SUPPORTS.minOf { s -> reach(routes, through, s)?.let { cheb(it, s) } ?: Int.MAX_VALUE }
            if (near > 1) bad += "door $z0: no door-support reachable from $through (closest $near)"
        }
        for (s in SUPPORTS) if (walkable(real, s)) bad += "support tile $s is not blocked"
        check(bad.isEmpty()) { bad.joinToString("\n") }
    }

    private fun reach(routes: RouteFinding, from: CoordGrid, to: CoordGrid): CoordGrid? {
        val route =
            routes.findRoute(level = 0, srcX = from.x, srcZ = from.z, destX = to.x, destZ = to.z, moveNear = true, maxWaypoints = 200)
        if (!route.success) return null
        return route.waypoints.lastOrNull()?.let { CoordGrid(it.x, it.z, 0) } ?: from
    }

    private fun cheb(a: CoordGrid, b: CoordGrid): Int = maxOf(kotlin.math.abs(a.x - b.x), kotlin.math.abs(a.z - b.z))

    private fun walkable(map: CollisionFlagMap, c: CoordGrid): Boolean =
        map.isZoneAllocated(c.x, c.z, c.level) && map[c.x, c.z, c.level] and BLOCKING == 0

    private companion object {
        /** Where the dungeon's cave entrance lands (loc_transports_hand.tsv). */
        val CAVE_LANDING = CoordGrid(2442, 10147, 0)
        const val DOOR_X = 2491
        val DOOR_Z = listOf(10130, 10146, 10162)
        val SUPPORTS = listOf(CoordGrid(2545, 10145, 0), CoordGrid(2545, 10141, 0), CoordGrid(2543, 10143, 0))
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
