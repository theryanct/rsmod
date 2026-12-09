package org.rsmod.content.skills.thieving

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.THIEVING_NEVER_FAIL
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.features.setThievingSuccessTenths
import org.rsmod.api.player.protect.interruptWeakQueues
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.content.interfaces.logout.tab.LogoutTabComponent
import org.rsmod.content.interfaces.logout.tab.LogoutTabScript
import org.rsmod.content.other.levelup.LevelUpScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.stat.PlayerSkillXPTable
import org.rsmod.map.CoordGrid

/**
 * Ryan 2026-11-30 22:45: auto-repeat pickpocketing could not be stopped. Each pickpocket queues
 * the next one at the end of its 2-tick delay; his walk clicks (ignored while delayed) and logout
 * clicks (they cleared the weak queue mid-delay, then the pickpocket queued the repeat anyway)
 * never stopped it, and logout was refused until his coin pouches capped.
 *
 * The guard (ProtectedAccess.weakQueue drops a re-queue after a stop click) is checked directly;
 * the real handlers (MoveGameClick, the logout tab button) must raise the stop during the delay, and
 * the player must be free to log out afterwards, also with a level-up box open.
 */
class ThievingAutoRepeatStopTest {
    @Test
    fun GameTestState.`a re-queue after a stop click is dropped, without one it is kept`() =
        runGameTest(Thieving::class) {
            // What every auto-repeat loop does at the end of its action (ProtectedAccess.weakQueue).
            player.withProtectedAccess { weakQueue(RepeatQueues.pickpocket_repeat, QUEUE_CYCLES) }
            assertTrue(player.weakQueueList.isNotEmpty) { "no click: the repeat must be queued; ${state()}" }
            player.weakQueueList.clear()
            // The click lands while the action runs (mid-delay): its re-queue is dropped.
            player.withProtectedAccess {
                player.interruptWeakQueues()
                weakQueue(RepeatQueues.pickpocket_repeat, QUEUE_CYCLES)
            }
            assertTrue(player.weakQueueList.isEmpty) { "queued after a stop click; ${state()}" }
        }

    @Test
    fun GameTestState.`a walk click during the pickpocket delay stops the repeat`() =
        runGameTest(Thieving::class) {
            pickpocket(startPickpocket())
            advanceUntil({ player.isDelayed }, timeoutTicks = 6) { "never delayed mid-pickpocket; ${state()}" }
            val before = player.inputInterrupts
            player.moveGameClick(player.coords.translateX(-1))
            advance(ticks = 1)
            assertTrue(player.inputInterrupts > before) { "the walk click didn't stop the loop; ${state()}" }
            assertStopped()
        }

    @Test
    fun GameTestState.`a logout click during the pickpocket delay stops the repeat, the next logs out`() =
        runGameTest(Thieving::class, LogoutTabScript::class) {
            player.ifOpenOverlay(interfaces.logout, components.toplevel_target_side10)
            pickpocket(startPickpocket())
            advanceUntil({ player.isDelayed }, timeoutTicks = 6) { "never delayed mid-pickpocket; ${state()}" }
            // Mid-delay the logout itself is refused (as in OSRS), but it stops the loop, so the
            // player is free (can log out) once the current pickpocket ends.
            val before = player.inputInterrupts
            player.ifButton(LogoutTabComponent.logout)
            advance(ticks = 1)
            assertTrue(player.inputInterrupts > before) { "the logout click didn't stop the loop; ${state()}" }
            assertStopped()
            assertLogsOut()
        }

    @Test
    fun GameTestState.`a level-up box mid-loop does not trap the player`() =
        runGameTest(Thieving::class, LogoutTabScript::class, LevelUpScript::class) {
            player.ifOpenOverlay(interfaces.logout, components.toplevel_target_side10)
            val npc = startPickpocket()
            // One pickpocket short of level 40: the first success opens the level-up box.
            player.statMap.setBaseLevel(stats.thieving, 39.toByte())
            player.statMap.setCurrentLevel(stats.thieving, 39.toByte())
            player.statMap.setFineXP(stats.thieving, PlayerSkillXPTable.getFineXPFromLevel(40) - 1)
            pickpocket(npc)
            advanceUntil({ player.ui.modals.isNotEmpty() }, timeoutTicks = 10) {
                "no level-up box after the pickpocket; ${state()}"
            }
            player.ifButton(LogoutTabComponent.logout)
            advance(ticks = 2)
            assertTrue(player.ui.modals.isEmpty()) { "the logout click left the level-up box open; ${state()}" }
            assertStopped()
            assertLogsOut()
        }

    /**
     * Control: an idle player's logout click logs out in this harness. With it, the cases above
     * that end "not busy" show a pickpocket leaves nothing that would block the logout.
     */
    @Test
    fun GameTestState.`an idle player's logout click logs out`() =
        runGameTest(LogoutTabScript::class) {
            player.ifOpenOverlay(interfaces.logout, components.toplevel_target_side10)
            advance(ticks = 2)
            assertLogsOut()
        }

    private fun GameTestScope.startPickpocket(): Npc {
        player.setFeature(Feature.AutoRepeatThieving, true)
        player.setThievingSuccessTenths(THIEVING_NEVER_FAIL)
        player.stats[stats.thieving] = 99
        val type = npcTypes.values.first { it.internalName == "man" }
        val start = CoordGrid(0, 50, 50, 20, 20)
        player.teleport(start)
        return spawnNpc(start.translateX(1), type)
    }

    private fun GameTestScope.pickpocket(npc: Npc) {
        val type = npcTypes.values.first { it.internalName == "man" }
        val op = type.op.indexOfFirst { it?.lowercase()?.trim() == "pickpocket" } + 1
        assertTrue(op in 1..5) { "man: pickpocket op slot $op" }
        when (op) {
            1 -> player.opNpc1(npc)
            2 -> player.opNpc2(npc)
            3 -> player.opNpc3(npc)
            4 -> player.opNpc4(npc)
            else -> player.opNpc5(npc)
        }
    }

    private companion object {
        /** Long enough that the queue isn't processed before the assertion. */
        const val QUEUE_CYCLES = 50
    }

    /** The pickpocket in progress may finish; it must not queue the repeat. */
    private fun GameTestScope.assertStopped() {
        advance(ticks = 4)
        assertTrue(player.weakQueueList.isEmpty) { "the repeat was queued after the click; ${state()}" }
        assertTrue(!player.isAccessProtected) { "still busy (can't log out); ${state()}" }
    }

    /** A logout click is accepted: the logout process consumes manualLogout and queues it. */
    private fun GameTestScope.assertLogsOut() {
        player.ifButton(LogoutTabComponent.logout)
        advance(ticks = 2)
        assertTrue(player.manualLogout || player.pendingLogout || player.loggingOut) {
            "logout refused; ${state()}"
        }
    }

    private fun GameTestScope.state(): String =
        "delayed=${player.isDelayed} modals=${player.ui.modals.values} " +
            "suspended=${player.activeCoroutine?.isSuspended} weakQueued=${player.weakQueueList.isNotEmpty} " +
            "interrupts=${player.inputInterrupts}"
}

/** The pickpocket repeat queue (Thieving's own refs are file-private). */
internal object RepeatQueues : QueueReferences() {
    val pickpocket_repeat = find("thieving_pickpocket_repeat")
}
