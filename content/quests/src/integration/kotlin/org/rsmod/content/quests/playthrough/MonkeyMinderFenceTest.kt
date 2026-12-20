package org.rsmod.content.quests.playthrough

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.constants
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.framework.NpcBarriers
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Strict walk (rsmod-backlog#1376): the Ardougne zoo's Monkey Minder spawns at 2603,3279 (the Wiki's tile), inside the
 * monkey pen (fence 21239, x 2600..2606, z 3276..3282, no gate on our map), so no tile outside reached him and Talk-to
 * said "I can't reach that!": Monkey Madness I's zoo step and the Ardougne Hard diary's monkey cage could only be done
 * by teleporting next to him. He is flagged across the barrier in `npc_barriers.tsv` (range 7: every tile of the pen
 * from the fence tile outside it), for him alone.
 *
 * The pen's real collision (walls and the locs inside it) is copied into the test map. The player stands outside the
 * north fence at [NORTH_FENCE], straight up from him (line of sight; the locs inside the pen block it from the east
 * side at his spawn).
 *
 * Control: a zoo monkey (`mm_zoo_monkey`, not flagged) in the same spot is still out of reach over the same fence.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MonkeyMinderFenceTest {
    @Test
    fun GameTestState.`the monkey minder is talked to over his pen fence`() {
        val real = checkNotNull(realCollision()) { "the real map's collision isn't loaded" }
        val flags = collision
        runGameTest(MonkeyMadnessI::class, NpcBarriers::class) {
            copyPen(real, flags)
            val minder = spawnNpc(MINDER, npcType("mm_monkey_minder"))
            player.teleport(NORTH_FENCE)
            talkTo(minder)
            val seen = advanceCollecting(ticks = 3)
            assertTrue(constants.dm_reach !in seen) { "Talk-to said: $seen" }
            assertTrue(player.activeCoroutine?.isSuspended == true) { "his conversation didn't open (messages: $seen)" }
            assertEquals(NORTH_FENCE, player.coords)
        }
    }

    @Test
    fun GameTestState.`another npc in the pen is still out of reach over the fence`() {
        val real = checkNotNull(realCollision()) { "the real map's collision isn't loaded" }
        val flags = collision
        runGameTest(MonkeyMadnessI::class, NpcBarriers::class) {
            copyPen(real, flags)
            val monkey = spawnNpc(MINDER, npcType("mm_zoo_monkey"))
            player.teleport(NORTH_FENCE)
            talkTo(monkey)
            val seen = advanceCollecting(ticks = 5)
            assertTrue(constants.dm_reach in seen) { "the zoo monkey was reached over the fence: $seen" }
        }
    }

    private fun GameTestScope.npcType(name: String): UnpackedNpcType =
        checkNotNull(npcTypes.values.firstOrNull { it.internalName == name }) { "no npc type $name" }

    /** Talk-to by the type's own op slot. */
    private fun GameTestScope.talkTo(npc: Npc) {
        val slot = npc.type.op.indexOfFirst { it.equals("Talk-to", ignoreCase = true) } + 1
        check(slot > 0) { "${npc.type.internalName} has no Talk-to op: ${npc.type.op.toList()}" }
        when (slot) {
            1 -> player.opNpc1(npc)
            2 -> player.opNpc2(npc)
            3 -> player.opNpc3(npc)
            else -> error("Talk-to on op $slot")
        }
    }

    /** The real flags (fence walls, locs in the pen) around the pen and the tile the player stands on. */
    private fun GameTestScope.copyPen(real: CollisionFlagMap, flags: CollisionFlagMap) {
        for (x in 2596..2611) {
            for (z in 3271..3288) {
                allocZoneCollision(CoordGrid(x, z, 0))
                val bits = real[x, z, 0]
                if (bits != 0) flags.add(x, z, 0, bits)
            }
        }
    }

    /** The game messages of the next [ticks] ticks (the capture client keeps one tick's). */
    private fun GameTestScope.advanceCollecting(ticks: Int): List<String> {
        val seen = ArrayList<String>()
        repeat(ticks) {
            advance()
            seen += client.filterIsInstance<MessageGame>().map { it.message }
        }
        return seen
    }

    private companion object {
        val MINDER = CoordGrid(2603, 3279, 0)
        val NORTH_FENCE = CoordGrid(2603, 3283, 0)
    }
}
