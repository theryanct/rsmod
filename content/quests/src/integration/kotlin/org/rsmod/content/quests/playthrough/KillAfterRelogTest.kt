package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.entity.NpcList
import org.rsmod.game.hit.HitType

/**
 * Repro (2026-11-30, HIGH): after a mid-relog onto a NEW slot, a 10000 hit queued on an npc never
 * lands ("did not die within 50 ticks": Ruff, WLB, Troll Romance, Myreque). The same kill without a
 * relog works. A plain spawned npc, no quest code: same slot as the control, new slot as the case.
 */
@Execution(ExecutionMode.SAME_THREAD)
class KillAfterRelogTest {
    class Deps @Inject constructor(val npcList: NpcList)

    @Test
    fun GameTestState.`a queued hit kills an npc after a relog on the same slot`() = kill(newSlot = false)

    @Test
    fun GameTestState.`a queued hit kills an npc after a relog onto a new slot`() = kill(newSlot = true)

    /** The quest case: the npc is attacking the player when the player logs out (Troll Romance, WLB). */
    @Test
    fun GameTestState.`a queued hit kills an npc that targeted the player before a relog onto a new slot`() =
        kill(newSlot = true, attacking = true)

    @Test
    fun GameTestState.`a queued hit kills an npc that targeted the player before a same-slot relog`() =
        kill(newSlot = false, attacking = true)

    /** The playthrough sequence: a mid-relog onto a new slot, then a later same-slot relog (WLB). */
    @Test
    fun GameTestState.`a queued hit kills an npc after a new-slot relog then a same-slot relog`() =
        kill(newSlot = true, attacking = true, then = false)

    /** New slot twice: 1 -> 2 -> 1. */
    @Test
    fun GameTestState.`a queued hit kills an npc after two new-slot relogs`() =
        kill(newSlot = true, attacking = true, then = true)

    private fun GameTestState.kill(newSlot: Boolean, attacking: Boolean = false, then: Boolean? = null) =
        runInjectedGameTest(Deps::class, null, NpcHitScript::class, NpcDeathScript::class) { deps ->
            val type = npcTypes.values.first { it.internalName == "man" }
            allocZoneCollision(player.coords)
            val npc = spawnNpc(player.coords.translate(1, 0), type)
            if (attacking) npc.opPlayer2(player)
            advance()
            val before = player.slotId
            relog(newSlot = newSlot)
            advance()
            if (then != null) {
                relog(newSlot = then)
                advance()
            }
            npc.heroPoints(player, 10000)
            npc.queueHit(player, 1, HitType.Typeless, 10000)
            advance(5)
            val state =
                "slot $before -> ${player.slotId}; npc hp=${npc.hitpoints} delayed=${npc.isDelayed} " +
                    "visible=${npc.isVisible} queues=${npc.queueList} interaction=${npc.interaction}"
            println("KILL-AFTER-RELOG newSlot=$newSlot then=$then attacking=$attacking: $state uid=${player.uid}")
            check(npc.hitpoints < type.hitpoints || deps.npcList[npc.slotId] !== npc) { "hit never landed: $state" }
        }
}
