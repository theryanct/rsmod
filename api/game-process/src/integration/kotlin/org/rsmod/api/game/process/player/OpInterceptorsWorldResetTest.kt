package org.rsmod.api.game.process.player

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.factory.npcTypeFactory
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.map.CoordGrid

/**
 * OpInterceptors' lists are process-wide: an interceptor registered in one game-test world must
 * not outlive it (it would act on that dead world's repositories). Each new world starts empty.
 */
class OpInterceptorsWorldResetTest {
    @Test
    fun GameTestState.`an interceptor from an earlier test world is gone in the next one`() {
        runGameTest {
            OpInterceptors.register(LeftoverNpcOp)
            assertEquals(LeftoverNpcOp.auditName, OpInterceptors.auditNpc(type, SPOT, op = 1))
        }
        runGameTest {
            assertNull(OpInterceptors.auditNpc(type, SPOT, op = 1)) { "the earlier world's interceptor is still registered" }
        }
    }

    private object LeftoverNpcOp : OpInterceptors.NpcOp {
        override fun claims(player: Player, npc: Npc, op: InteractionOp): Boolean = true

        override suspend fun ProtectedAccess.run(npc: Npc, op: InteractionOp) {}

        override fun auditCovers(type: UnpackedNpcType, coords: CoordGrid, op: Int): Boolean = true
    }

    private companion object {
        val SPOT = CoordGrid(0, 50, 50, 30, 30)
        val type = npcTypeFactory.create(id = 64_904) { name = "Leftover check" }
    }
}
