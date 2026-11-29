package org.rsmod.content.minigames.pyramidplunder

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.player.SessionStateEvent
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.varbit.UnpackedVarBitType
import org.rsmod.map.CoordGrid

/**
 * Pyramid Plunder relog safety (relog() saves through the production pipelines and reloads): a
 * run lives in memory, so a logout mid-run drops it and saves the player outside the north door
 * (Wiki: leaving always puts you there), artefacts kept. A crash-login from a mid-run save does
 * the same; a login in the lobby (level 3) is left alone.
 */
class PyramidPlunderRelogTest {
    @Test
    fun GameTestState.`logging out mid-run puts the player outside the north door with the artefacts`() =
        runGameTest(PyramidPlunderScript::class) {
            startRun()
            player.inv[5] = InvObj(comb())

            relog()
            assertEquals(OUTSIDE, player.coords)
            assertEquals(1, player.inv.count(comb()))
            advance(ticks = 2)
            assertEquals(OUTSIDE, player.coords)
        }

    @Test
    fun GameTestState.`a crash-login inside a tomb room lands outside the north door`() =
        runGameTest(PyramidPlunderScript::class) {
            allocZoneCollision(OUTSIDE)
            player.clearInv()
            player.placeAt(ROOM_3)
            player.inv[0] = InvObj(comb())
            player.setVarBit(urn1(), 1)

            eventBus.publish(SessionStateEvent.Login(player))
            advance(ticks = 1)
            assertEquals(OUTSIDE, player.coords)
            assertEquals(1, player.inv.count(comb()))
            assertEquals(0, player.vars[urn1()])
        }

    @Test
    fun GameTestState.`a login in the pyramid lobby stays in the lobby`() =
        runGameTest(PyramidPlunderScript::class) {
            allocZoneCollision(OUTSIDE)
            player.placeAt(LOBBY)
            eventBus.publish(SessionStateEvent.Login(player))
            advance(ticks = 1)
            assertEquals(LOBBY, player.coords)
        }

    private fun GameTestScope.comb(): UnpackedObjType = firstObjType { it.internalName == "ntk_ivory_comb" }

    private fun GameTestScope.urn1(): UnpackedVarBitType =
        cacheTypes.varbits.values.first { it.internalName == "ntk_urn1_state" }

    private fun GameTestScope.startRun() {
        player.setBaseLevel(stats.thieving, 99)
        player.setCurrentLevel(stats.thieving, 99)
        player.clearInv()
        allocZoneCollision(LOBBY)
        allocZoneCollision(ROOM_1)
        allocZoneCollision(OUTSIDE)
        val mummyType = npcTypes.values.first { it.internalName == "ntk_mummy_guardian" }
        val mummy = spawnNpc(LOBBY.translateX(1), mummyType)
        player.teleport(LOBBY)
        advance(ticks = 1)
        player.opNpc3(mummy)
        advanceUntil({ player.coords == ROOM_1 }, timeoutTicks = 10) {
            "Start-minigame did not put the player in room 1: ${player.coords}"
        }
    }

    private companion object {
        val LOBBY = CoordGrid(1934, 4420, 3)
        val ROOM_1 = CoordGrid(1927, 4477, 0)
        val ROOM_3 = CoordGrid(1977, 4471, 0)
        val OUTSIDE = CoordGrid(3289, 2801, 0)
    }
}
