package org.rsmod.content.other.pets

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.map.CoordGrid

/**
 * A world animal's "Pet" op (not a follower): the South Falador Farm dog gives its Wiki ("Dog
 * (NPC)") chat message. Without the bind the op does nothing (no message).
 */
@Execution(ExecutionMode.SAME_THREAD)
class PettableNpcsTest {
    @Test
    fun GameTestState.`petting the farm dog gives its wiki message`() =
        runGameTest(Pets::class) {
            val type = npcTypes.values.first { it.internalName == "dog" }
            val op = type.op.indexOfFirst { it.equals("Pet", ignoreCase = true) } + 1
            assertTrue(op == 1) { "dog: Pet op slot $op" }
            val start = CoordGrid(0, 50, 50, 21, 18)
            allocZoneCollision(start)
            player.teleport(start)
            val dog = spawnNpc(start.translateX(1), type)
            client.clear()
            player.opNpc1(dog)
            // advance() clears the capture client: check each tick.
            advanceUntil({ DOG_MESSAGE in messages() }, timeoutTicks = 6) {
                "no petting message; got ${messages()}"
            }
        }

    private fun GameTestScope.messages(): List<String> =
        client.filterIsInstance<MessageGame>().map { it.message }

    private companion object {
        const val DOG_MESSAGE = "He tries to lick your hands as you pet him."
    }
}
