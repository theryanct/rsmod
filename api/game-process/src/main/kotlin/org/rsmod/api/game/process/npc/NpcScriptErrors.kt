package org.rsmod.api.game.process.npc

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.registry.npc.NpcRegistry
import org.rsmod.api.utils.logging.GameExceptionHandler
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.vars.VarBitOverflowException

/**
 * Script-error recovery for npc scripts (ai, queues, timers, hunt, interactions). An error used
 * to despawn the npc for good (a quest npc vanishing = a silent quest blocker). Now: log
 * SCRIPT_ERROR (gameplay-problems.log), cancel the npc's coroutine/queues and put it back in its
 * default mode. Only an npc erroring [LOOP_LIMIT] times within [LOOP_WINDOW_CYCLES] is despawned.
 */
@Singleton
public class NpcScriptErrors
@Inject
constructor(
    private val mapClock: MapClock,
    private val registry: NpcRegistry,
    private val exceptionHandler: GameExceptionHandler,
) {
    private val recentErrors = HashMap<Int, ArrayDeque<Int>>()

    public inline fun guard(npc: Npc, phase: String, block: Npc.() -> Unit) {
        try {
            block(npc)
        } catch (e: Exception) {
            recover(npc, phase, e)
        } catch (e: NotImplementedError) {
            recover(npc, phase, e)
        }
    }

    public fun recover(npc: Npc, phase: String, e: Throwable): Unit =
        with(npc) {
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
            logger.error(e) {
                "SCRIPT_ERROR phase=npc-$phase npc=$this coords=$coords count=${errors.size} " +
                    "ex=${e::class.simpleName}: ${e.message} frames=[$frames]"
            }
            // Integration suite: a varbit overflow fails the test instead of being recovered.
            if (e is VarBitOverflowException && VarBitOverflowException.strict) throw e
            if (errors.size >= LOOP_LIMIT) {
                errors.clear()
                registry.del(this)
                exceptionHandler.handle(e) { "Repeated script errors for npc: $this; despawned." }
                return
            }
            runCatching { cancelActiveCoroutine() }
            runCatching { queueList.clear() }
            runCatching { defaultMode() }
        }

    private companion object {
        private val logger = InlineLogger()
        private const val LOOP_LIMIT = 5
        private const val LOOP_WINDOW_CYCLES = 10
    }
}
