package org.rsmod.content.skills.farming

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.farmingLvl
import org.rsmod.api.player.stat.statBoost
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.movement.RouteRequestCoord
import org.rsmod.map.CoordGrid

/**
 * The Farming Guild's tier gates ([FarmingGuildTiers], Wiki "Farming Guild"): below 65 Farming
 * the west wing's gate (t2) stops the player, below 85 the north wing's (t3). At the level, or
 * boosted to it, they walk through; once inside, a lower level still walks out. A logout in the
 * advanced tier saves the player in the central area. The test world copies the real map's
 * collision flags only (GameTestScope's TestModule adds no locs to the loc registry), so every
 * walk follows a line checked clear against the cache's collision (square 4922):
 * t2 along z 3729 (the gate leaves are walls on their south/north edges), t3 along x 1248, the
 * courtyard along x 1247 (trees, book stands and shelves stand on x 1246, the 2x2 fountain on
 * 1248-1249,3729-3730), and outside along z 3720 (the 2x2 statues start at z 3721).
 */
class FarmingGuildTiersTest {
    @Test
    fun GameTestState.`the west wing needs 65 farming, boosts count`() =
        runGameTest(FarmingGuildTiers::class) {
            // Refused at 64: the player stops on the central side of the gate tile.
            enterAt(level = 64, start = T2_OUTSIDE, dest = T2_INSIDE)
            assertStaysOut { it.x > T2_GATE_X }
            assertEquals(T2_STOP, player.coords, "should stop on the tile before the gate")
            // At 65: through to the wing.
            enterAt(level = 65, start = T2_OUTSIDE, dest = T2_INSIDE)
            assertArrives(T2_INSIDE)
            // Dropping below 65 inside: no expulsion, and walking out is allowed.
            walkOut(level = 1, dest = T2_OUTSIDE)
            // Base 64 boosted to 65 enters.
            enterAt(level = 64, start = T2_OUTSIDE, dest = T2_INSIDE, boost = 1)
            assertArrives(T2_INSIDE)
        }

    @Test
    fun GameTestState.`the north wing needs 85 farming, boosts count`() =
        runGameTest(FarmingGuildTiers::class) {
            enterAt(level = 84, start = T3_OUTSIDE, dest = T3_INSIDE)
            assertStaysOut { it.z < T3_GATE_Z }
            assertEquals(T3_STOP, player.coords, "should stop on the tile before the gate")
            enterAt(level = 85, start = T3_OUTSIDE, dest = T3_INSIDE)
            assertArrives(T3_INSIDE)
            walkOut(level = 1, dest = T3_OUTSIDE)
            enterAt(level = 84, start = T3_OUTSIDE, dest = T3_INSIDE, boost = 1)
            assertArrives(T3_INSIDE)
        }

    @Test
    fun GameTestState.`walks elsewhere in and outside the guild are not stopped at level 1`() =
        runGameTest(FarmingGuildTiers::class) {
            // Control: the barrier only stops a step onto a gate tile. Level 1 walks the central
            // courtyard and outside the main door, and steps sideways along each gate line on
            // the stop tiles (inside the barrier's `from` range, without crossing the gate).
            enterAt(level = 1, start = COURTYARD_SOUTH, dest = COURTYARD_NORTH)
            assertArrives(COURTYARD_NORTH)
            enterAt(level = 1, start = T2_STOP, dest = T2_SIDEWAYS)
            assertArrives(T2_SIDEWAYS)
            enterAt(level = 1, start = T3_STOP, dest = T3_SIDEWAYS)
            assertArrives(T3_SIDEWAYS)
            enterAt(level = 1, start = OUTSIDE_EAST, dest = OUTSIDE_WEST)
            assertArrives(OUTSIDE_WEST)
        }

    @Test
    fun GameTestState.`a logout in the advanced tier logs back in at the centre`() =
        runGameTest(FarmingGuildTiers::class) {
            alloc()
            player.setBaseLevel(stats.farming, 99)
            player.teleport(T3_INSIDE)
            advance(ticks = 1)
            assertTrue(FarmingGuildTiers.inAdvanced(player.coords)) { "not in the advanced tier: ${player.coords}" }
            relog()
            assertEquals(FarmingGuildTiers.CENTRAL, player.coords)
        }

    /** A minimap click on [dest] (the route is processed by the real movement processor). */
    private fun GameTestScope.walkTo(dest: CoordGrid) {
        player.routeRequest = RouteRequestCoord(dest)
    }

    private fun GameTestScope.alloc() {
        val tiles =
            listOf(
                T2_OUTSIDE, T2_INSIDE, T3_OUTSIDE, T3_INSIDE, FarmingGuildTiers.CENTRAL,
                COURTYARD_SOUTH, COURTYARD_NORTH, OUTSIDE_EAST, OUTSIDE_WEST,
            )
        for (tile in tiles) {
            allocZoneCollision(tile)
        }
    }

    private fun GameTestScope.enterAt(level: Int, start: CoordGrid, dest: CoordGrid, boost: Int = 0) {
        alloc()
        player.setBaseLevel(stats.farming, level)
        player.setCurrentLevel(stats.farming, level)
        if (boost > 0) player.statBoost(stats.farming, boost, 0)
        assertEquals(level + boost, player.farmingLvl) { "farming level not set" }
        player.teleport(start)
        advance(ticks = 1)
        walkTo(dest)
    }

    private fun GameTestScope.walkOut(level: Int, dest: CoordGrid) {
        player.setCurrentLevel(stats.farming, level)
        walkTo(dest)
        assertArrives(dest)
    }

    /** Every tick for [WALK_TICKS] ticks the player is on the allowed side, and never reaches the wing. */
    private fun GameTestScope.assertStaysOut(allowed: (CoordGrid) -> Boolean) {
        repeat(WALK_TICKS) {
            advance(ticks = 1)
            assertTrue(allowed(player.coords)) { "walked through the gate below the level: ${player.coords}" }
        }
    }

    private fun GameTestScope.assertArrives(dest: CoordGrid) {
        repeat(WALK_TICKS) {
            if (player.coords == dest) return
            advance(ticks = 1)
        }
        assertEquals(dest, player.coords, "did not arrive")
    }

    private companion object {
        const val WALK_TICKS = 24

        /** Cache square 4922: t2 gate tiles at x 1243, z 3729-3730; the west wing lies west. */
        const val T2_GATE_X = 1243
        val T2_OUTSIDE = CoordGrid(1246, 3729, 0)
        val T2_INSIDE = CoordGrid(1239, 3729, 0)
        /** The central-side tile next to the t2 gate tile, where a refused walk ends. */
        val T2_STOP = CoordGrid(1244, 3729, 0)

        /** Cache square 4922: t3 gate tiles at z 3745, x 1248-1249; the north wing lies north. */
        const val T3_GATE_Z = 3745
        val T3_OUTSIDE = CoordGrid(1248, 3741, 0)
        val T3_INSIDE = CoordGrid(1248, 3750, 0)
        /** The central-side tile next to the t3 gate tile, where a refused walk ends. */
        val T3_STOP = CoordGrid(1248, 3744, 0)

        /** Controls: the central courtyard (x 1245-1252) and the path outside the main door. */
        val COURTYARD_SOUTH = CoordGrid(1247, 3726, 0)
        val COURTYARD_NORTH = CoordGrid(1247, 3741, 0)
        /**
         * Sideways steps along each gate line, from the stop tile (decoded clear; the gate-side
         * walls 34467/34468 block x 1243-1244 only at z 3728 and 3731, and 1247/1250 at z 3744).
         */
        val T2_SIDEWAYS = CoordGrid(1244, 3730, 0)
        val T3_SIDEWAYS = CoordGrid(1249, 3744, 0)
        val OUTSIDE_EAST = CoordGrid(1252, 3720, 0)
        val OUTSIDE_WEST = CoordGrid(1244, 3720, 0)
    }
}
