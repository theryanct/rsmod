package org.rsmod.content.minigames.roguesden

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.stat
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.player.SessionStateEvent
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid

/**
 * Rogues' Den relog safety (relog() saves through the production pipelines and reloads): a run
 * lives in memory, so a logout mid-maze drops it and saves the player in the lobby, as every way
 * out of the maze does (Wiki): the mystic jewel goes and Prayer, Thieving and Agility are
 * restored. A crash-login from a mid-run save does the same; a login in the lobby is left alone.
 */
class RoguesDenRelogTest {
    @Test
    fun GameTestState.`logging out mid-maze puts the player in the lobby without the jewel`() =
        runGameTest(RoguesDenScript::class) {
            enterMaze()
            assertEquals(1, player.inv.count(jewel()))
            assertEquals(0, player.stat(stats.prayer))
            player.setCurrentLevel(stats.agility, 40)

            relog()
            assertEquals(LOBBY, player.coords)
            assertEquals(0, player.inv.count(jewel()))
            assertEquals(60, player.stat(stats.agility))
            assertEquals(30, player.stat(stats.prayer))
            advance(ticks = 2)
            assertEquals(LOBBY, player.coords)
        }

    @Test
    fun GameTestState.`a crash-login inside the maze lands in the lobby`() =
        runGameTest(RoguesDenScript::class) {
            allocZoneCollision(LOBBY)
            player.setBaseLevel(stats.agility, 60)
            player.setCurrentLevel(stats.agility, 20)
            player.clearInv()
            player.placeAt(DEEP_IN_MAZE)
            player.inv[0] = InvObj(jewel())

            eventBus.publish(SessionStateEvent.Login(player))
            advance(ticks = 1)
            assertEquals(LOBBY, player.coords)
            assertEquals(0, player.inv.count(jewel()))
            assertEquals(60, player.stat(stats.agility))
        }

    @Test
    fun GameTestState.`a login in the lobby stays in the lobby`() =
        runGameTest(RoguesDenScript::class) {
            for (tile in listOf(LOBBY, TRAPDOOR_ARRIVAL)) {
                player.placeAt(tile)
                eventBus.publish(SessionStateEvent.Login(player))
                advance(ticks = 1)
                assertEquals(tile, player.coords)
            }
        }

    private fun GameTestScope.jewel(): UnpackedObjType = firstObjType { it.internalName == "roguesden_gem" }

    private fun GameTestScope.enterMaze() {
        for (stat in listOf(stats.agility, stats.thieving)) {
            player.setBaseLevel(stat, 60)
            player.setCurrentLevel(stat, 60)
        }
        player.setBaseLevel(stats.prayer, 30)
        player.setCurrentLevel(stats.prayer, 30)
        player.clearInv()
        player.clearInv(player.worn)
        allocZoneCollision(DOORWAY)
        allocZoneCollision(MAZE_START)
        val doorway = placeMapLoc(DOORWAY, findLocTypes { it.internalName == "roguesden_mazeentrance" }.first())
        player.teleport(LOBBY)
        advance(ticks = 1)
        player.opLoc1(doorway)
        advanceUntil({ player.coords == MAZE_START }, timeoutTicks = 10) {
            "the doorway did not put the player in the maze: ${player.coords}"
        }
    }

    private companion object {
        val DOORWAY = CoordGrid(3056, 4991, 1)
        val LOBBY = CoordGrid(3056, 4990, 1)
        val TRAPDOOR_ARRIVAL = CoordGrid(3061, 4985, 1)
        val MAZE_START = CoordGrid(3056, 4992, 1)
        val DEEP_IN_MAZE = CoordGrid(3039, 4999, 1)
    }
}
