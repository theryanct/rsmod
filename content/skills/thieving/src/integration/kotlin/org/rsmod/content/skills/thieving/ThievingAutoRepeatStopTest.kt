package org.rsmod.content.skills.thieving

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.THIEVING_NEVER_FAIL
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.features.setThievingSuccessTenths
import org.rsmod.api.player.protect.interruptWeakQueues
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.map.CoordGrid

/**
 * Ryan 2026-11-30 22:45: auto-repeat pickpocketing could not be stopped. Each pickpocket re-queues
 * the next one at the end of its 2-tick delay; his walk clicks (ignored while delayed) and logout
 * clicks (they cleared the weak queue mid-delay) never stopped it, and logout was refused until
 * the coin pouches capped. A walk click (what MoveGameClickHandler does, delayed or not) or a
 * logout click must stop the loop after the current pickpocket, so the player can log out.
 */
class ThievingAutoRepeatStopTest {
    @Test
    fun GameTestState.`a walk click during the pickpocket delay stops auto-repeat`() =
        runGameTest(Thieving::class) {
            val npc = startLoop()
            // The click lands while the current pickpocket is mid-delay (the case that failed).
            advanceUntil({ player.isDelayed }, timeoutTicks = 5) { "never delayed mid-pickpocket" }
            player.interruptWeakQueues()
            assertLoopStops(npc)
        }

    @Test
    fun GameTestState.`a click between pickpockets stops auto-repeat too`() =
        runGameTest(Thieving::class) {
            val npc = startLoop()
            advanceUntil({ !player.isDelayed && player.weakQueueList.isNotEmpty }, timeoutTicks = 6) {
                "no pending repeat between pickpockets"
            }
            player.interruptWeakQueues()
            assertLoopStops(npc)
        }

    private fun GameTestScope.startLoop(): Npc {
        player.setFeature(Feature.AutoRepeatThieving, true)
        player.setThievingSuccessTenths(THIEVING_NEVER_FAIL)
        player.stats[stats.thieving] = 99
        val type = npcTypes.values.first { it.internalName == "man" }
        val op = type.op.indexOfFirst { it?.lowercase()?.trim() == "pickpocket" } + 1
        assertTrue(op in 1..5) { "man: pickpocket op slot $op" }
        val start = CoordGrid(0, 50, 50, 20, 20)
        player.teleport(start)
        val npc = spawnNpc(start.translateX(1), type)
        when (op) {
            1 -> player.opNpc1(npc)
            2 -> player.opNpc2(npc)
            3 -> player.opNpc3(npc)
            4 -> player.opNpc4(npc)
            else -> player.opNpc5(npc)
        }
        // The loop is running: at least two pickpockets (xp gains) without further clicks.
        val first = picks()
        var gains = 0
        var last = first
        advanceUntil({ picks().let { if (it != last) { gains++; last = it }; gains >= 2 } }, timeoutTicks = 20) {
            "auto-repeat never repeated: $gains xp gains"
        }
        return npc
    }

    private fun GameTestScope.assertLoopStops(npc: Npc) {
        // The pickpocket in progress may finish; nothing after it.
        advance(ticks = 4)
        val settled = picks()
        advance(ticks = 12)
        assertTrue(settled == picks()) { "pickpocketing kept repeating after the click (npc=$npc)" }
        assertTrue(player.weakQueueList.isEmpty) { "a repeat is still queued" }
        assertTrue(!player.isAccessProtected) {
            "still busy (can't log out): delayed=${player.isDelayed} modals=${player.ui.modals.values} " +
                "suspended=${player.activeCoroutine?.isSuspended}"
        }
    }

    /** Successful pickpockets so far (each one gives the same Thieving xp; never-fail is on). */
    private fun GameTestScope.picks(): Int = player.statMap.getFineXP(stats.thieving)
}
