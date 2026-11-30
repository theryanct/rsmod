package org.rsmod.api.game.process.player

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.player.forceDisconnect
import org.rsmod.api.player.output.InputLog
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.ui.ifClose
import org.rsmod.api.utils.logging.GameExceptionHandler
import org.rsmod.events.EventBus
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Player
import org.rsmod.game.vars.VarBitOverflowException

/**
 * The one script-error recovery for player-run scripts (main cycle: coroutines, queues, timers,
 * areas, interactions; input cycle: packet handlers such as buttons, dialogue resumes and inv
 * ops). A script error must never kick or freeze the player (Ryan rule): log SCRIPT_ERROR (WARN+
 * goes to gameplay-problems.log), cancel the failing coroutine/queues/interaction, close modals
 * and tell the player. Only a player erroring [LOOP_LIMIT] times within [LOOP_WINDOW_CYCLES] is
 * disconnected (a loop guard against an error repeating every tick).
 */
@Singleton
public class PlayerScriptErrors
@Inject
constructor(
    private val mapClock: MapClock,
    private val eventBus: EventBus,
    private val exceptionHandler: GameExceptionHandler,
) {
    /** Per-player recent script-error cycles, for the loop guard. */
    private val recentErrors = HashMap<Int, ArrayDeque<Int>>()

    public inline fun guard(player: Player, phase: String, block: Player.() -> Unit) {
        try {
            block(player)
        } catch (e: Exception) {
            recover(player, phase, e)
        } catch (e: NotImplementedError) {
            recover(player, phase, e)
        }
    }

    public fun recover(player: Player, phase: String, e: Throwable): Unit =
        with(player) {
            val now = mapClock.cycle
            val errors = recentErrors.getOrPut(slotId) { ArrayDeque() }
            errors.addLast(now)
            while (errors.isNotEmpty() && now - errors.first() > LOOP_WINDOW_CYCLES) {
                errors.removeFirst()
            }
            val frames =
                e.stackTrace
                    .filter { it.className.startsWith("org.rsmod.content") }
                    .take(4)
                    .joinToString(" < ") {
                        "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}"
                    }
            InputLog.tag(this, InputLog.Outcome.SCRIPT_ERROR) {
                "${e::class.simpleName}: ${e.message}"
            }
            InputLog.resolve(this, InputLog.Outcome.SCRIPT_ERROR)
            logger.error(e) {
                "SCRIPT_ERROR phase=$phase player=$username coords=$coords interaction=$interaction " +
                    "count=${errors.size} ex=${e::class.simpleName}: ${e.message} frames=[$frames]"
            }
            // Integration suite: a varbit overflow is a content bug that must fail the test, not
            // be recovered (live keeps the no-kick recovery below).
            if (e is VarBitOverflowException && VarBitOverflowException.strict) throw e
            if (errors.size >= LOOP_LIMIT) {
                errors.clear()
                forceDisconnect()
                exceptionHandler.handle(e) { "Repeated script errors for player: $this; disconnected." }
                return
            }
            runCatching { cancelActiveCoroutine() }
            runCatching { queueList.clear() }
            runCatching { weakQueueList.clear() }
            runCatching { clearInteraction() }
            runCatching { ifClose(eventBus) }
            runCatching { mes("Something went wrong - this has been logged.") }
        }

    private companion object {
        private val logger = InlineLogger()
        private const val LOOP_LIMIT = 5
        private const val LOOP_WINDOW_CYCLES = 10
    }
}
