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
 * transport row covers it. Three up/down pairs from the climbs that rule took off the baseline (both
 * locs of each pair are among them), in three regions, climbed both ways with the ladder fallback
 * loaded too: the transport row wins and the player lands on the real tile and
 * level. The guess would not: up from Brimhaven Dungeon's level 0 it lands on the surface, the
 * bamboo ladder's guess stops on level 1, and Hosidius's ladder comes up 128 tiles from the hole.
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
    fun GameTestState.`Hosidius dungeon ladder goes down from the surface and back up`() =
        runGameTest(TransportFallback::class, LadderFallback::class) {
            climb(
                "hosdun_entrance_ladder_hole",
                "Climb-down",
                CoordGrid(1702, 3574, 0),
                listOf(CoordGrid(1830, 9973, 0)),
            )
            climb("hosdun_entrance_ladder", "Climb-up", CoordGrid(1830, 9974, 0), listOf(CoordGrid(1702, 3575, 0)))
        }

    /**
     * The cache stores these on level 1 under a bridge (level-1 LINK_BELOW), and the game, like
     * GameMapDecoder, stands them on level 0, where their transport row is. Placed with the map's own
     * angle, the player starting on the row's origin tile.
     */
    @Test
    fun GameTestState.`bridge-level climbs on level 0 take their transport row`() =
        runGameTest(TransportFallback::class, LadderFallback::class) {
            climb(
                "pandemonium_ladder_down",
                "Climb-down",
                CoordGrid(3046, 2980, 0),
                listOf(CoordGrid(1503, 4642, 0)),
                LocAngle.West,
                stand = CoordGrid(3046, 2979, 0),
            )
            climb(
                "zeah_cata_exit_02",
                "Climb-up",
                CoordGrid(1650, 9986, 0),
                listOf(CoordGrid(1469, 3653, 0)),
                LocAngle.South,
                stand = CoordGrid(1649, 9986, 0),
            )
            climb(
                "slp_basement_exit",
                "Climb-up",
                CoordGrid(3733, 9683, 0),
                listOf(CoordGrid(3720, 3307, 0)),
                LocAngle.East,
                stand = CoordGrid(3732, 9683, 0),
            )
            climb(
                "hunterguild_stairs_up01",
                "Climb-up",
                CoordGrid(1557, 9448, 0),
                listOf(CoordGrid(1557, 3047, 0), CoordGrid(1558, 3047, 0)),
                LocAngle.West,
                stand = CoordGrid(1557, 9451, 0),
            )
        }

    /**
     * Climbs [name]'s [op] at [at] (placed at [angle]) from [stand]; the player must land on one of
     * [expected] (the rows for a wide loc).
     */
    private fun GameTestScope.climb(
        name: String,
        op: String,
        at: CoordGrid,
        expected: List<CoordGrid>,
        angle: LocAngle = LocAngle.West,
        stand: CoordGrid = at.translateX(-1),
    ) {
        val type = findLocTypes { it.internalName == name }.first()
        val slot = type.op.indexOfFirst { it.equals(op, ignoreCase = true) } + 1
        check(slot in 1..5) { "$name has no '$op' op (ops=${type.op.toList()})" }
        allocZoneCollision(at)
        val loc = placeMapLoc(at, type, LocShape.CentrepieceStraight, angle)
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
