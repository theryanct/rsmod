package org.rsmod.content.other.commands

import java.util.concurrent.atomic.AtomicInteger

/**
 * Last-chance save before an update exit. Players still registered when the logout wait runs out
 * (stuck or failed logout, e.g. a throwing logout handler) get one forced save each; the exit
 * waits until every forced save has called back or [maxSaveWaitTicks] pass.
 */
class ShutdownSaveGate<T>(private val maxSaveWaitTicks: Int) {
    private val pending = AtomicInteger(0)
    private var started = false
    private var waited = 0

    /** Queues [save] for each of [remaining] once; [save] must invoke its callback when done. */
    fun forceSaveOnce(remaining: Collection<T>, save: (T, () -> Unit) -> Unit): Int {
        if (started) return 0
        started = true
        pending.set(remaining.size)
        for (player in remaining) {
            try {
                save(player) { pending.decrementAndGet() }
            } catch (e: Exception) {
                pending.decrementAndGet()
                throw e
            }
        }
        return remaining.size
    }

    /** Call once per tick after [forceSaveOnce]; true when it is safe to exit. */
    fun readyToExit(): Boolean = started && (pending.get() <= 0 || ++waited >= maxSaveWaitTicks)

    val pendingSaves: Int
        get() = pending.get()
}

/** How an update exit reports forced saves that didn't call back in time. */
enum class UnconfirmedSaves { None, LeftToShutdown, Unconfirmed }

/**
 * rsmod-backlog#1293: during a server stop (GameLifecycle.PreShutdown) the saver has left its loop,
 * so it can't confirm in time. Its shutdown writes the queue (or logs its own error), so those saves
 * aren't lost and get no ERROR. Outside a stop they really are unconfirmed.
 */
fun unconfirmedSaves(pending: Int, serverStopping: Boolean): UnconfirmedSaves =
    when {
        pending <= 0 -> UnconfirmedSaves.None
        serverStopping -> UnconfirmedSaves.LeftToShutdown
        else -> UnconfirmedSaves.Unconfirmed
    }
