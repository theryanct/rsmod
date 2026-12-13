package org.rsmod.content.generic.locs.transports

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.locs.ladders.LadderFallback
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid

/**
 * tools/ci/climb_pairs.py counts a climb as served (not left to the ladder guess) when a loc
 * transport row covers it. Three of the climbs that rule took off the baseline, picked by a seeded
 * random draw from three regions, climbed both ways (the way back by the partner loc's row) with
 * the ladder fallback loaded too: the transport row wins and the player lands on the real tile and
 * level. The guess would not: up from Brimhaven Dungeon's level 0 it lands on the surface, and the
 * bamboo ladder's guess stops on level 1.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ServedClimbsTest {
    @Test
    fun GameTestState.`Brimhaven Dungeon cave stairs climb between levels 0 and 2`() =
        runGameTest(TransportFallback::class, LadderFallback::class) {
            climb("karam_dungeon_cavestairs", "Walk-up", CoordGrid(2648, 9592, 0), listOf(CoordGrid(2643, 9595, 2)))
            climb(
                "karam_dungeon_cavestairs_lev2_down",
                "Walk-down",
                CoordGrid(2644, 9593, 2),
                listOf(CoordGrid(2649, 9591, 0)),
            )
        }

    @Test
    fun GameTestState.`Ape Atoll bridge ladder climbs between levels 0 and 2`() =
        runGameTest(TransportFallback::class, LadderFallback::class) {
            climb("mm_bridge_ladder", "Climb-up", CoordGrid(2803, 2734, 0), listOf(CoordGrid(2803, 2733, 2)))
            climb("mm_bridge_ladder_top", "Climb-down", CoordGrid(2803, 2734, 2), listOf(CoordGrid(2803, 2735, 0)))
        }

    @Test
    fun GameTestState.`Hunter Guild stairs go down to the guild basement and back`() =
        runGameTest(TransportFallback::class, LadderFallback::class) {
            climb(
                "hunterguild_stairs_down01_combined",
                "Climb-down",
                CoordGrid(1556, 3048, 0),
                listOf(CoordGrid(1557, 9451, 0), CoordGrid(1558, 9451, 0)),
            )
            climb(
                "hunterguild_stairs_up01",
                "Climb-up",
                CoordGrid(1557, 9450, 0),
                listOf(CoordGrid(1557, 3047, 0), CoordGrid(1558, 3047, 0)),
            )
        }

    /** Climbs [name]'s [op] at [at]; the player must land on one of [expected] (the rows for a wide loc). */
    private fun GameTestScope.climb(name: String, op: String, at: CoordGrid, expected: List<CoordGrid>) {
        val type = findLocTypes { it.internalName == name }.first()
        val slot = type.op.indexOfFirst { it.equals(op, ignoreCase = true) } + 1
        check(slot in 1..5) { "$name has no '$op' op (ops=${type.op.toList()})" }
        allocZoneCollision(at)
        val loc = placeMapLoc(at, type, LocShape.CentrepieceStraight, LocAngle.West)
        val stand = at.translateX(-1)
        allocZoneCollision(stand)
        player.teleport(stand)
        when (slot) {
            1 -> player.opLoc1(loc)
            2 -> player.opLoc2(loc)
            3 -> player.opLoc3(loc)
            4 -> player.opLoc4(loc)
            else -> player.opLoc5(loc)
        }
        var ticks = 0
        while (player.coords !in expected && ticks < 10) {
            advance(ticks = 1)
            ticks++
        }
        assertTrue(player.coords in expected) {
            "$name '$op' at $at: landed on ${player.coords}, want one of $expected"
        }
    }
}
