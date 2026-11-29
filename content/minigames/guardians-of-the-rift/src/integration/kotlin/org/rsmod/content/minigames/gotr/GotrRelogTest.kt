package org.rsmod.content.minigames.gotr

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.player.SessionStateEvent
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid

/**
 * Guardians of the Rift relog safety (relog() saves through the production pipelines and
 * reloads): a game lives in memory, so a logout mid-game drops it and saves the player in the
 * lobby south of the barrier, with the guardian fragments and essence gone (Wiki: they go when
 * you leave the area). A crash-login from a mid-game save does the same; a login in the lobby is
 * left alone.
 */
class GotrRelogTest {
    @Test
    fun GameTestState.`logging out mid-game puts the player in the lobby without fragments or essence`() =
        runGameTest(GotrScript::class) {
            startGame()
            player.inv[0] = InvObj(fragment(), 20)
            player.inv[1] = InvObj(essence())

            relog()
            assertEquals(LOBBY, player.coords)
            assertEquals(0, player.inv.count(fragment()))
            assertEquals(0, player.inv.count(essence()))
            advance(ticks = 2)
            assertEquals(LOBBY, player.coords)
        }

    @Test
    fun GameTestState.`a crash-login inside the arena lands in the lobby`() =
        runGameTest(GotrScript::class) {
            allocZoneCollision(LOBBY)
            player.clearInv()
            player.placeAt(ARENA)
            player.inv[0] = InvObj(fragment(), 20)

            eventBus.publish(SessionStateEvent.Login(player))
            advance(ticks = 1)
            assertEquals(LOBBY, player.coords)
            assertEquals(0, player.inv.count(fragment()))
        }

    @Test
    fun GameTestState.`a crash-login at a runic altar keeps the spot but takes the essence`() =
        runGameTest(GotrScript::class) {
            player.clearInv()
            player.placeAt(AIR_ALTAR)
            player.inv[0] = InvObj(essence())

            eventBus.publish(SessionStateEvent.Login(player))
            advance(ticks = 1)
            assertEquals(AIR_ALTAR, player.coords)
            assertEquals(0, player.inv.count(essence()))
        }

    @Test
    fun GameTestState.`a login in the lobby stays in the lobby`() =
        runGameTest(GotrScript::class) {
            player.placeAt(LOBBY)
            eventBus.publish(SessionStateEvent.Login(player))
            advance(ticks = 1)
            assertEquals(LOBBY, player.coords)
        }

    private fun GameTestScope.fragment(): UnpackedObjType =
        firstObjType { it.internalName == "gotr_guardian_fragment" }

    private fun GameTestScope.essence(): UnpackedObjType =
        firstObjType { it.internalName == "gotr_guardian_essence" }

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
        val BARRIER = CoordGrid(3615, 9483, 0)
        val LOBBY = CoordGrid(3615, 9480, 0)
        val ARENA = CoordGrid(3615, 9500, 0)
        val AIR_ALTAR = CoordGrid(2841, 4830, 0)
    }
}
