package org.rsmod.content.minigames.gotr

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.inv.LocUOpScript
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid

/**
 * Quest unlock gate on the Guardians of the Rift cosmic portal (Lost City; Ryan 12-08: every quest
 * unlock is locked until the quest is done; unlock_probes.py listed it as never refused in a test).
 * A cosmic portal talisman used on the cosmic guardian in a game: before Lost City refused (authored
 * line), the talisman kept and the player stays in the arena; after, the player is taken to the altar.
 */
class GotrQuestGateTest {
    @Test
    fun GameTestState.`the cosmic portal needs lost city`() =
        // LocUOpScript is the inv bridge that forwards an item-on-loc op to onOpLocU scripts.
        runGameTest(GotrScript::class, LocUOpScript::class) {
            startGame()
            player.setFeature(Feature.QuestGates, true)
            player.setBaseLevel(stats.runecrafting, COSMIC_LEVEL)
            // The quests module isn't on this source set's classpath: Lost City's varp by name.
            val zanaris = cacheTypes.varps.values.first { it.internalName == "zanaris" }
            val talisman = firstObjType { it.internalName == "gotr_portal_talisman_cosmic" }
            val portalTile = player.coords.translate(2, 0)
            allocZoneCollision(portalTile)
            val portal = placeMapLoc(portalTile, findLocTypes { it.internalName == "gotr_portal_cosmic" }.first())
            player.inv[0] = InvObj(talisman)

            VarPlayerIntMapSetter.set(player, zanaris, LOST_CITY_COMPLETE - 1)
            val inArena = player.coords
            player.useOnLoc(portal, invSlot = 0)
            val heard = advanceCollecting(6)
            assertTrue(REFUSAL in heard) { "refusal not heard; messages $heard" }
            assertTrue(player.coords.chebyshevDistance(inArena) <= 3) { "entered before lost city: ${player.coords}" }
            assertEquals(1, player.inv.count(talisman), "talisman used before lost city")

            VarPlayerIntMapSetter.set(player, zanaris, LOST_CITY_COMPLETE)
            player.useOnLoc(portal, invSlot = 0)
            advanceCollecting(6)
            assertTrue(player.coords.chebyshevDistance(inArena) > 50) { "not taken to the cosmic altar: ${player.coords}" }
        }

    private fun GameTestScope.advanceCollecting(ticks: Int): List<String> {
        val seen = mutableListOf<String>()
        repeat(ticks) {
            advance()
            seen += client.mapOf(MessageGame::message)
        }
        return seen
    }

    /** As GotrRelogTest: through the barrier into a game. */
    private fun GameTestScope.startGame() {
        player.clearInv()
        allocZoneCollision(BARRIER)
        allocZoneCollision(LOBBY)
        val barrier = placeMapLoc(BARRIER, findLocTypes { it.internalName == "gotr_barrier" }.first())
        player.teleport(BARRIER.translateZ(-1))
        advance(ticks = 1)
        player.opLoc1(barrier)
        advanceUntil({ player.coords.z > BARRIER.z }, timeoutTicks = 10) {
            "the barrier did not let the player into the arena: ${player.coords}"
        }
    }

    private companion object {
        const val COSMIC_LEVEL = 27
        /** LostCity.COMPLETE (zanaris varp). */
        const val LOST_CITY_COMPLETE = 6
        const val REFUSAL = "You need to complete Lost City to enter this portal."
        val BARRIER = CoordGrid(3615, 9483, 0)
        val LOBBY = CoordGrid(3615, 9480, 0)
    }
}
