package org.rsmod.content.areas.misc.worldspawns

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid

/**
 * Wall beasts (Wiki): the hole grabs a player who stops in front of it without a spiny helmet;
 * with one, "Your helmet repels the wall beast!" and it becomes the wall beast (backlog: the world
 * spawned the combat form, which just attacked anyone).
 */
@Execution(ExecutionMode.SAME_THREAD)
class WallBeastsTest {
    @Test
    fun GameTestState.`no helmet - the hole grabs and stays a hole`() =
        runGameTest(WallBeasts::class) {
            val hole = spawnNpc(HOLE, npcTypes.values.first { it.internalName == "swamp_wallbeast" })
            player.setCurrentLevel(stats.hitpoints, 99)
            player.placeAt(HOLE.translate(1, 0))
            // advance() clears captured messages before each tick: stop on the tick that sends it.
            advanceUntil({ "A giant hand appears and grabs your head." in client.mapOf<MessageGame, String> { it.message } }, timeoutTicks = 4)
            assertEquals("swamp_wallbeast", hole.visType.internalName, "the hole emerged without a helmet")
        }

    @Test
    fun GameTestState.`spiny helmet - repelled, the wall beast emerges`() =
        runGameTest(WallBeasts::class) {
            val hole = spawnNpc(HOLE, npcTypes.values.first { it.internalName == "swamp_wallbeast" })
            val helmet = objTypes.values.first { it.internalName == "wallbeast_spike_helmet" }
            player.worn[Wearpos.Hat.slot] = InvObj(helmet, 1)
            player.setCurrentLevel(stats.hitpoints, 99)
            player.placeAt(HOLE.translate(1, 0))
            // advance() clears captured messages before each tick: stop on the tick that sends it.
            advanceUntil({ "Your helmet repels the wall beast!" in client.mapOf<MessageGame, String> { it.message } }, timeoutTicks = 4)
            assertEquals("swamp_wallbeast_combat", hole.visType.internalName, "no wall beast")
        }

    private companion object {
        val HOLE = CoordGrid(0, 49, 149, 25, 11)
    }
}
