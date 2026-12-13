package org.rsmod.content.travel.obelisks.test

import jakarta.inject.Inject
import net.rsprot.protocol.game.incoming.resumed.ResumePauseButton
import net.rsprot.protocol.util.CombinedId
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.net.rsprot.handlers.ResumePauseButtonHandler
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.travel.obelisks.WildernessObelisks
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.map.CoordGrid

/**
 * Wilderness obelisk "Activate" (Wiki "Wilderness Obelisk"): touching a corner of the level 13
 * obelisk lights all four corners; after the delay everyone in the centre 3x3 (the toucher, who
 * walked in after touching, and a player who never touched it) lands on the same tile of the
 * rolled obelisk's 3x3 with the Wiki message, a player just outside the grid stays put, and the
 * corners revert. The level 44 and 19 obelisks activate too. Set Destination / Teleport to
 * Destination do nothing before the Hard Wilderness Diary reward is claimed, then the scroll menu
 * sets the favourite and Teleport to Destination sends the grid there.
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

    @Test
    fun GameTestState.`the level 44 obelisk activates`() =
        runGameTest(WildernessObelisks::class) { activateLands("wilderness_portal_stone_0", LEVEL_44, LEVEL_19, 1) }

    @Test
    fun GameTestState.`the level 19 obelisk activates`() =
        runGameTest(WildernessObelisks::class) { activateLands("wilderness_portal_stone_4", LEVEL_19, LEVEL_44, 4) }

    class Deps @Inject constructor(val resume: ResumePauseButtonHandler, val diaries: AchievementDiaries)

    @Test
    fun GameTestState.`destination ops need the hard diary, then teleport to the favourite`() =
        runInjectedGameTest(Deps::class, null, WildernessObelisks::class) { deps ->
            val corners = site("wilderness_portal_stone_3", ORIGIN)
            val glowing = locType("wilderness_portal_stone_glowing")
            for (dx in -1..1) for (dz in -1..1) allocZoneCollision(LEVEL_19.translate(dx, dz))
            player.placeAt(ORIGIN.translate(-1, -2))

            player.opLoc3(corners[0])
            advance(ticks = 3)
            assertModalNotOpen(interfaces.menu)
            val favourite = cacheTypes.varps.values.first { it.internalName == "wilderness_obelisk_destination" }
            player.setVarp(favourite, LEVEL_19_INDEX + 1) // A favourite is set: only the diary gate can refuse.
            player.opLoc2(corners[0])
            advance(ticks = 3)
            check(CORNERS.none { locIds(it).contains(glowing.id) }) { "Teleport to Destination worked without the diary" }
            player.setVarp(favourite, 0) // The menu below must set it.

            deps.diaries.setClaimed(player, DiaryRegion.Wilderness, DiaryTier.Hard)
            player.opLoc3(corners[0])
            advanceUntil({ player.ui.containsModal(interfaces.menu) }, timeoutTicks = 5) { "no destination menu" }
            val list = components.menu_list
            client.queue(deps.resume, ResumePauseButton(CombinedId(list.interfaceId, list.component), LEVEL_19_INDEX))
            advance(ticks = 2)
            check(player.vars[favourite] == LEVEL_19_INDEX + 1) { "favourite not set: ${player.vars[favourite]}" }

            player.opLoc2(corners[0])
            advanceUntil({ CORNERS.all { locIds(it).contains(glowing.id) } }, timeoutTicks = 10) {
                "Teleport to Destination never lit the corners"
            }
            player.teleport(ORIGIN.translate(0, 1))
            advanceUntil({ player.coords.chebyshevDistance(LEVEL_19) <= 1 }, timeoutTicks = 20) {
                "no teleport to the favourite: ${player.coords}"
            }
            assertEquals(LEVEL_19.translate(0, 1), player.coords)
            assertMessageSent(MESSAGE)
        }

    /** Activates the obelisk named [stone] at [origin] with the roll pinned to [index] ([dest]). */
    private fun GameTestScope.activateLands(stone: String, origin: CoordGrid, dest: CoordGrid, index: Int) {
        val corners = site(stone, origin)
        for (dx in -1..1) for (dz in -1..1) allocZoneCollision(dest.translate(dx, dz))
        player.placeAt(origin.translate(-1, -2))
        random.next = index
        player.opLoc1(corners[0])
        advance(ticks = 2)
        player.teleport(origin.translate(0, -1))
        advanceUntil({ player.coords.chebyshevDistance(dest) <= 1 }, timeoutTicks = 20) {
            "$stone: no teleport, at ${player.coords}"
        }
        assertEquals(dest.translate(0, -1), player.coords)
        assertMessageSent(MESSAGE)
    }

    /** Places [stone]'s four corners around [origin]; the south-west one first. */
    private fun GameTestScope.site(stone: String, origin: CoordGrid): List<BoundLocInfo> {
        val type = locType(stone)
        return listOf(-2 to -2, -2 to 2, 2 to -2, 2 to 2).map { (dx, dz) ->
            val at = origin.translate(dx, dz)
            allocZoneCollision(at)
            placeMapLoc(at, type)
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

        /** Level 19 and 44 obelisk centres (Wiki; Shortest Path): indexes 1 and 4. */
        val LEVEL_19 = CoordGrid(3227, 3667, 0)
        val LEVEL_44 = CoordGrid(2980, 3866, 0)
        const val LEVEL_19_INDEX = 1

        val CORNERS =
            listOf(ORIGIN.translate(-2, -2), ORIGIN.translate(-2, 2), ORIGIN.translate(2, -2), ORIGIN.translate(2, 2))

        const val MESSAGE = "Ancient magic teleports you somewhere in the Wilderness!"
    }
}
