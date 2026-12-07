package org.rsmod.content.bosses

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.barrows.Brother
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.RouteFinding

/**
 * Each crypt's dig landing (Brother.cryptLanding) is inside the crypt: on the booted server's real
 * map it routes to its own stairs and sarcophagus with no fallback (a tile behind the crypt wall
 * would not). Ryan, 12-06: Verac's dig put him behind the wall.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BarrowsCryptRouteTest {
    @Test
    fun GameTestState.`every crypt landing reaches its stairs and sarcophagus`() = runAdvancedGameTest { advanced ->
        val real = advanced.readOnly.collision
        val routes = RouteFinding(real)
        val bad = ArrayList<String>()
        for (b in Brother.entries) {
            val from = b.cryptLanding()
            check(real.isZoneAllocated(from.x, from.z, from.level)) { "no real collision at $from" }
            fun reach(what: String, dest: CoordGrid, w: Int, l: Int, angle: Int) {
                val route =
                    routes.findRoute(
                        level = from.level, srcX = from.x, srcZ = from.z, destX = dest.x, destZ = dest.z,
                        destWidth = w, destLength = l, locAngle = angle, locShape = 10,
                        moveNear = false, maxWaypoints = 50,
                    )
                if (!route.success || route.alternative) bad += "${b.name} $from -> $what $dest: success=${route.success}"
            }
            reach("stairs", b.stairsTile(), 1, 3, STAIRS_ANGLE.getValue(b))
            val (sarc, angle) = SARCOPHAGI.getValue(b)
            reach("sarcophagus", sarc, 2, 3, angle)
        }
        check(bad.isEmpty()) { "Crypt landings cut off:\n" + bad.joinToString("\n") }
    }

    private companion object {
        /** Cache map (plane 3): barrows_stairs_* rotations. */
        val STAIRS_ANGLE =
            mapOf(Brother.Ahrim to 1, Brother.Dharok to 1, Brother.Guthan to 0, Brother.Karil to 0, Brother.Torag to 3, Brother.Verac to 2)
        /** Cache map (plane 3): barrow_*_sarcophagus tiles and rotations (2x3 locs). */
        val SARCOPHAGI =
            mapOf(
                Brother.Ahrim to (CoordGrid(3555, 9698, 3) to 0),
                Brother.Dharok to (CoordGrid(3554, 9714, 3) to 3),
                Brother.Guthan to (CoordGrid(3538, 9703, 3) to 1),
                Brother.Karil to (CoordGrid(3550, 9682, 3) to 0),
                Brother.Torag to (CoordGrid(3569, 9685, 3) to 0),
                Brother.Verac to (CoordGrid(3573, 9705, 3) to 0),
            )
    }
}
