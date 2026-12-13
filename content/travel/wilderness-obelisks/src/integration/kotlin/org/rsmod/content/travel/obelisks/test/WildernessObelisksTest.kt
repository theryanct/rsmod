package org.rsmod.content.travel.obelisks.test

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.travel.obelisks.WildernessObelisks
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.map.CoordGrid

/**
 * Wilderness obelisk "Activate" (Wiki "Wilderness Obelisk"): touching a corner of the level 13
 * obelisk lights all four corners; after the delay everyone in the centre 3x3 (the toucher, who
 * walked in after touching, and a player who never touched it) lands on the same tile of the
 * rolled obelisk's 3x3 with the Wiki message, a player just outside the grid stays put, and the
 * corners revert.
 */
class WildernessObelisksTest {
    @Test
    fun GameTestState.`activate sends everyone in the grid to the rolled obelisk and reverts`() =
        runGameTest(WildernessObelisks::class) {
            val stone = locType("wilderness_portal_stone_3")
            val glowing = locType("wilderness_portal_stone_glowing")
            val placed =
                CORNERS.map { corner ->
                    allocZoneCollision(corner)
                    placeMapLoc(corner, stone)
                }
            for (dx in -1..1) for (dz in -1..1) allocZoneCollision(DEST.translate(dx, dz))

            val toucher = player
            toucher.placeAt(ORIGIN.translate(-1, -2)) // East of the south-west corner, outside the grid.
            val bystander = registerPlayer(ORIGIN.translate(-1, 1))
            val outside = registerPlayer(ORIGIN.translate(2, 0))

            random.next = LEVEL_50_INDEX // The destination roll.
            player.opLoc1(placed[0])
            advanceUntil({ CORNERS.all { locIds(it).contains(glowing.id) } }, timeoutTicks = 10) {
                "the corners never lit: ${CORNERS.map { locIds(it) }}"
            }
            check(!random.pending) { "the destination roll did not read the pin" }

            player.teleport(ORIGIN.translate(1, 0)) // The toucher steps into the grid.
            advance()
            check(player.coords == ORIGIN.translate(1, 0)) { "toucher not in the grid: ${player.coords}" }

            advanceUntil({ bystander.coords.chebyshevDistance(DEST) <= 1 }, timeoutTicks = 20) {
                "no teleport: toucher=${player.coords} bystander=${bystander.coords}"
            }
            assertEquals(DEST.translate(1, 0), player.coords)
            assertEquals(DEST.translate(-1, 1), bystander.coords)
            assertEquals(ORIGIN.translate(2, 0), outside.coords)
            assertMessageSent(MESSAGE, player)
            assertMessageSent(MESSAGE, bystander)
            assertMessageNotSent(MESSAGE, outside)

            advanceUntil({ CORNERS.none { locIds(it).contains(glowing.id) } }, timeoutTicks = 5) {
                "the corners never reverted: ${CORNERS.map { locIds(it) }}"
            }
            for (corner in CORNERS) {
                check(locIds(corner).contains(stone.id)) { "corner $corner not back: ${locIds(corner)}" }
            }
        }

    private fun GameTestScope.locType(name: String): UnpackedLocType =
        findLocTypes { it.internalName == name }.first()

    private fun GameTestScope.locIds(at: CoordGrid): List<Int> =
        findLocs(at).filter { it.coords == at }.map { it.id }.toList()

    private companion object {
        /** Level 13 obelisk centre (Wiki; Shortest Path). */
        val ORIGIN = CoordGrid(3156, 3620, 0)

        /** Level 50 obelisk centre (Wiki; Shortest Path): index 5 of the six. */
        val DEST = CoordGrid(3307, 3916, 0)
        const val LEVEL_50_INDEX = 5

        val CORNERS =
            listOf(ORIGIN.translate(-2, -2), ORIGIN.translate(-2, 2), ORIGIN.translate(2, -2), ORIGIN.translate(2, 2))

        const val MESSAGE = "Ancient magic teleports you somewhere in the Wilderness!"
    }
}
