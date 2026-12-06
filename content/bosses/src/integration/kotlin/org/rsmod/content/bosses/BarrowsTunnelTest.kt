package org.rsmod.content.bosses

import java.util.Random
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.barrows.BarrowsDoors
import org.rsmod.content.bosses.barrows.PUZZLES
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.RouteFinding

/**
 * Barrows tunnels. Default (per Ryan): every door is open and the door locs are gone, so each
 * ladder room walks to the chest on the booted server's real map with no door ops. With the "Barrows doors +
 * puzzle" feature: the door layout always leads to the chest; the puzzle data follows its rule.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BarrowsTunnelTest {
    @Test
    fun GameTestState.`every ladder room walks to the chest with no door ops`() = runAdvancedGameTest { advanced ->
        // The booted server's real map, after BarrowsScript's startup removed the door locs (a
        // test scope's own collision starts empty).
        val real = advanced.readOnly.collision
        check(real.isZoneAllocated(CHEST.x, CHEST.z, CHEST.level)) { "the real map has no collision at the chest $CHEST" }
        val routes = RouteFinding(real)
        val bad = ArrayList<String>()
        for (corner in CORNERS) {
            val route =
                routes.findRoute(
                    level = 0,
                    srcX = corner.x,
                    srcZ = corner.z,
                    destX = CHEST.x,
                    destZ = CHEST.z,
                    moveNear = true,
                    maxWaypoints = 200,
                )
            val end = route.waypoints.lastOrNull()
            val inRoom = end != null && end.x in 3546..3557 && end.z in 9689..9700
            if (!route.success || !inRoom) bad += "$corner -> chest: success=${route.success} end=$end"
        }
        check(bad.isEmpty()) { "Tunnels not open:\n" + bad.joinToString("\n") }
    }

    @Test
    fun `every layout opens one chest door and reaches the chest from every ladder room`() {
        repeat(500) { seed ->
            val rng = Random(seed.toLong())
            val open = BarrowsDoors.layout { rng.nextInt(it) }
            val chestDoors = open.filter { it in BarrowsDoors.CHEST_DOORS }
            check(chestDoors.size == 1) { "seed $seed: chest doors open $chestDoors" }
            for (corner in listOf("NW", "NE", "SW", "SE")) {
                val reach = BarrowsDoors.reachable(open, corner)
                check("C" in reach) { "seed $seed: no way from $corner to the chest (open $open)" }
            }
        }
    }

    @Test
    fun `each puzzle's answer is the first sequence model minus 3`() {
        for (p in PUZZLES) check(p.sequence[0] - 3 in p.answers) { "puzzle ${p.sequence}: no answer in ${p.answers}" }
    }

    private companion object {
        /** Beside each corner room's ladder (where the hidden tunnel lands the player). */
        val CORNERS =
            listOf(CoordGrid(3535, 9711, 0), CoordGrid(3567, 9711, 0), CoordGrid(3535, 9679, 0), CoordGrid(3567, 9679, 0))
        val CHEST = CoordGrid(3551, 9695, 0)
    }
}
