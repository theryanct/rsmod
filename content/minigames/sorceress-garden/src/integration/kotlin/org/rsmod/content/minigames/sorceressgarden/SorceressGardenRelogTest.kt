package org.rsmod.content.minigames.sorceressgarden

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.player.SessionStateEvent
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid

/**
 * Sorceress's Garden relog safety (relog() saves through the production pipelines and reloads):
 * in OSRS the elementals always patrol and a logout doesn't throw you out, so a relog inside a
 * seasonal garden keeps the player there with their sq'irks, and the garden's patrols start
 * again (an elemental next to you still catches you).
 */
class SorceressGardenRelogTest {
    @Test
    fun GameTestState.`logging out in the winter garden keeps the player there with the sq'irk`() =
        runGameTest(SorceressGardenScript::class) {
            player.clearInv()
            allocZoneCollision(WINTER_OUTSIDE)
            allocZoneCollision(WINTER_INSIDE)
            allocZoneCollision(CENTRE)
            val gate = placeMapLoc(WINTER_GATE, findLocTypes { it.internalName == "100_osman_door_winter" }.first())
            player.teleport(WINTER_OUTSIDE)
            advance(ticks = 1)
            player.opLoc1(gate)
            advanceUntil({ player.coords == WINTER_INSIDE }, timeoutTicks = 10) {
                "the winter gate did not let the player in: ${player.coords}"
            }
            player.inv[0] = InvObj(sqirk())

            relog()
            assertEquals(WINTER_INSIDE, player.coords)
            assertEquals(1, player.inv.count(sqirk()))
        }

    @Test
    fun GameTestState.`a login in the winter garden restarts its patrols`() =
        runGameTest(SorceressGardenScript::class) {
            allocZoneCollision(CENTRE)
            player.clearInv()
            // The first winter elemental starts a third of the way from the gate to the tree.
            player.placeAt(ON_PATROL)
            player.inv[0] = InvObj(sqirk())

            eventBus.publish(SessionStateEvent.Login(player))
            advanceUntil({ player.coords == CENTRE }, timeoutTicks = 10) {
                "no elemental caught the player after login: ${player.coords}"
            }
            assertEquals(1, player.inv.count(sqirk()))
        }

    @Test
    fun GameTestState.`a login in the central garden starts no patrols`() =
        runGameTest(SorceressGardenScript::class) {
            player.placeAt(CENTRE.translateX(2))
            eventBus.publish(SessionStateEvent.Login(player))
            advance(ticks = 5)
            assertEquals(CENTRE.translateX(2), player.coords)
        }

    private fun GameTestScope.sqirk(): UnpackedObjType = firstObjType { it.internalName == "osman_squirk_winter" }

    private companion object {
        val CENTRE = CoordGrid(2913, 5471, 0)
        val WINTER_GATE = CoordGrid(2903, 5470, 0)
        val WINTER_OUTSIDE = CoordGrid(2904, 5470, 0)
        val WINTER_INSIDE = CoordGrid(2902, 5470, 0)
        val ON_PATROL = CoordGrid(2899, 5471, 0)
    }
}
