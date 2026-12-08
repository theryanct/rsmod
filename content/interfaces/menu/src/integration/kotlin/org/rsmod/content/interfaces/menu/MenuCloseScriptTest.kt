package org.rsmod.content.interfaces.menu

import net.rsprot.protocol.game.outgoing.misc.player.RunClientScript
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.ui.ifCloseModals
import org.rsmod.api.player.ui.ifOpenMainModal
import org.rsmod.api.testing.GameTestState

/**
 * Ryan's P1 (2026-12-07): after building POH furniture, the bank's Search closed the bank. Every
 * interface whose cs2 blocks the chatbox input (`chatdefault_stopinput`) must send
 * `chatdefault_restoreinput` (cs2 2158) when it closes, or the client's next chatbox input runs
 * `if_close` on whatever modal is open.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MenuCloseScriptTest {
    @Test
    fun GameTestState.`closing a stop-input interface restores the chatbox input`() =
        runGameTest(MenuCloseScript::class) {
            val missing = mutableListOf<String>()
            for (type in StopInputInterfaces.all) {
                player.ifOpenMainModal(type, eventBus)
                advance(ticks = 1)
                client.clearOutgoing()
                player.ifCloseModals(eventBus)
                // advance() clears the capture each tick: collect before and after it.
                val sent = client.filterIsInstance<RunClientScript>().map { it.id }.toMutableList()
                advance(ticks = 1)
                sent += client.filterIsInstance<RunClientScript>().map { it.id }
                if (RESTORE_INPUT !in sent)
                    missing += "${type.internalName ?: type.id} (sent $sent)"
            }
            assertTrue(missing.isEmpty()) { "No chatdefault_restoreinput on close: $missing" }
        }

    private companion object {
        const val RESTORE_INPUT = 2158
    }
}
