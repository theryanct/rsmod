package org.rsmod.content.quests.framework

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.forceDisconnect
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.entity.Player
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Every quest that pays through [commitOnClose] relies on this: leaving the game during the chat pays
 * before the save. The real game cycle closes the chat (PlayerMainProcess) and then logs out
 * (PlayerLogoutProcess), which publishes the logout event and queues the save right after it. The
 * character is saved and read back at that event. The playthrough runner's relog can't show this: it
 * saves without closing the chat.
 */
@Execution(ExecutionMode.SAME_THREAD)
class CommitOnCloseLogoutTest {
    @Test
    fun GameTestState.`a logout during the chat saves the reward`() = leave { it.manualLogout = true }

    @Test
    fun GameTestState.`a lost connection during the chat saves the reward`() = leave { it.clientDisconnected.set(true) }

    @Test
    fun GameTestState.`a server shutdown during the chat saves the reward`() = leave { it.pendingShutdown = true }

    @Test
    fun GameTestState.`a kick during the chat saves the reward`() = leave { it.forceDisconnect() }

    private fun GameTestState.leave(how: (Player) -> Unit) =
        runInjectedGameTest(LogoutHook::class, HookModule, LogoutHookScript::class) { hook ->
            var paid = 0
            var saves = 0
            hook.onLogout = {
                characterDatabase.save(it)
                saves++
            }
            val before = player.statMap.getFineXP(stats.cooking)
            player.withProtectedAccess {
                commitOnClose({
                    paid++
                    statAdvance(stats.cooking, 1000.0)
                }) {
                    mesbox("The last line.")
                }
            }
            advance(ticks = 2)
            assertEquals(0, paid, "the reward must still be pending while the chat is open")
            assertEquals(before, player.statMap.getFineXP(stats.cooking), "xp while the chat is open")

            how(player)
            advanceUntil({ player.loggingOut }, timeoutTicks = LOGOUT_TICKS) { "never logged out in $LOGOUT_TICKS ticks" }

            assertEquals(1, saves, "logout saves")
            assertEquals(1, paid, "times paid")
            val saved = characterDatabase.load().statMap.getFineXP(stats.cooking)
            assertTrue(saved > before, "the save lacks the reward: $saved fine xp, $before before the chat")
            assertEquals(player.statMap.getFineXP(stats.cooking), saved, "saved xp")
        }

    private class LogoutHook {
        var onLogout: (Player) -> Unit = {}
    }

    private class LogoutHookScript @Inject constructor(private val hook: LogoutHook) : PluginScript() {
        override fun ScriptContext.startup() {
            onPlayerLogout { hook.onLogout(player) }
        }
    }

    private object HookModule : AbstractModule() {
        override fun configure() {
            bind(LogoutHook::class.java).`in`(Scopes.SINGLETON)
        }
    }

    private companion object {
        /** A lost connection logs out after a 16 tick grace period. */
        const val LOGOUT_TICKS = 30
    }
}
