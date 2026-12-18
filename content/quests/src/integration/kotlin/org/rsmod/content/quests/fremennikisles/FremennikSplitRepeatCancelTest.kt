package org.rsmod.content.quests.fremennikisles

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid

/**
 * Splitting arctic pine logs at the Neitiznot stump used a `delay()` loop, so a delayed player's
 * walk click was dropped until every log was split (rsmod-backlog#887). It now waits with
 * `weakDelay`, which a walk click cancels; the log is only taken after the wait, so none is lost.
 */
class FremennikSplitRepeatCancelTest {
    @Test
    fun GameTestState.`walking away stops splitting logs`() =
        runGameTest(FremennikIslesBridges::class) {
            allocZoneCollision(SQUARE)
            // Main's FrisBridgeLocs / FrisBridgeObjs are internal (not visible here): by name.
            val stump = placeMapLoc(SQUARE, findLocTypes { it.internalName == "iznot_shield_stump" }.first())
            player.teleport(SQUARE.translateX(-1))
            player.setFeature(Feature.ResourcesNeverDeplete, false)
            player.setBaseLevel(stats.woodcutting, 99)
            player.setCurrentLevel(stats.woodcutting, 99)
            val log = firstObjType { it.internalName == "arctic_pine_log" }
            val axe = firstObjType { it.internalName == "bronze_axe" }
            player.clearInv()
            player.inv[0] = InvObj(axe)
            repeat(LOGS) { player.inv[1 + it] = InvObj(log) }
            advance(ticks = 1)

            player.opLoc1(stump)
            // Right after a split: under the old delay() loop the player is delayed here.
            advanceUntil({ player.count(log) < LOGS }, timeoutTicks = 20)
            val left = player.count(log)
            assertTrue(left in 1 until LOGS, "expected a partial run, $left logs left")

            val start = player.coords
            player.moveGameClick(start.translateX(-4))
            advance(ticks = 12)
            assertNotEquals(start, player.coords, "the walk click was dropped")
            assertEquals(left, player.count(log), "splitting kept consuming logs after the walk")
        }

    private companion object {
        const val LOGS = 5
        /** An empty map square, so no real collision is in the way. */
        val SQUARE = CoordGrid(0, 50, 50, 34, 31)
    }
}
