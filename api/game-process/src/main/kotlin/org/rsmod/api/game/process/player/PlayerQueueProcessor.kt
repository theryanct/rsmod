package org.rsmod.api.game.process.player

import jakarta.inject.Inject
import java.util.Collections
import java.util.IdentityHashMap
import org.rsmod.api.player.events.PlayerQueueEvents
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.ui.ifClose
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Player
import org.rsmod.game.queue.PlayerQueueList
import org.rsmod.game.queue.QueueCategory

public class PlayerQueueProcessor
@Inject
constructor(private val eventBus: EventBus, private val protectedAccess: ProtectedAccessLauncher) {
    public fun process(player: Player) {
        if (player.queueList.strongQueues > 0) {
            player.ifClose(eventBus)
        }
        player.publishExpiredQueues()
        player.publishExpiredWeakQueues()
    }

    private fun Player.publishExpiredQueues() {
        if (queueList.isEmpty) return
        val before = snapshot(queueList)
        var pass = 0
        while (queueList.isNotEmpty) {
            if (++pass > MAX_PASSES) {
                // Safety net: never hang the game thread on one player's queues; the rest wait a tick.
                PlayerQueueSpin.report(this, pass)
                break
            }
            var processedNone = true

            val iterator = queueList.iterator() ?: break
            while (iterator.hasNext()) {
                val queue = iterator.next()

                if (queue.shouldCloseModals()) {
                    ifClose(eventBus)
                }

                val held = queue.heldCycle == currentMapClock
                if (queue.processedCycle != currentMapClock) {
                    queue.processedCycle = currentMapClock
                    if (counts(queue, held, pass, before)) queue.remainingCycles--
                }

                val accelerate = pendingLogout && queue.category == QueueCategory.LongAccelerate.id
                if (accelerate && !held) {
                    queue.remainingCycles = 0
                }

                if (queue.remainingCycles > 0) {
                    continue
                }

                if (canLaunchQueue(queue)) {
                    processedNone = false
                    iterator.remove()
                    withHold(queueList, queue, before) { publish(queue) }
                }
            }
            iterator.cleanUp()

            if (processedNone || queueList.size == 1) {
                break
            }
        }
    }

    /**
     * Whether [queue] counts down now. The first pass keeps the OSRS "speed-up" quirk (an entry a
     * handler appends behind the iterator is counted down and can run this tick; the death queue
     * tests pin it), one level deep. A held entry (a self-requeue, or anything an entry added this
     * tick adds: PlayerQueueList.add) and, on later passes, any entry added this tick wait for the
     * next tick. Without that a 1-tick re-queue ran again within the same tick, forever while any
     * other entry was pending (rsmod-backlog#1223).
     */
    private fun counts(
        queue: PlayerQueueList.Queue,
        held: Boolean,
        pass: Int,
        before: Set<PlayerQueueList.Queue>,
    ): Boolean = !held && (pass == 1 || queue in before || queue.remainingCycles <= 0)

    /** Runs [publish] with [list]'s hold set for [queue] (see PlayerQueueList.holdId). */
    private inline fun Player.withHold(
        list: PlayerQueueList,
        queue: PlayerQueueList.Queue,
        before: Set<PlayerQueueList.Queue>,
        publish: () -> Unit,
    ) {
        list.holdId = queue.id
        list.holdCycle = currentMapClock
        list.holdAll = queue !in before
        try {
            publish()
        } finally {
            list.holdId = -1
            list.holdAll = false
        }
    }

    /** The entries queued before this player's turn: anything else was queued by a handler. */
    private fun snapshot(list: PlayerQueueList): Set<PlayerQueueList.Queue> {
        val set = Collections.newSetFromMap(IdentityHashMap<PlayerQueueList.Queue, Boolean>())
        list.iterator()?.let { start ->
            while (start.hasNext()) set += start.next()
            start.cleanUp()
        }
        return set
    }

    private fun PlayerQueueList.Queue.shouldCloseModals(): Boolean =
        category == QueueCategory.Strong.id || category == QueueCategory.Soft.id

    private fun Player.canLaunchQueue(queue: PlayerQueueList.Queue): Boolean =
        queue.category == QueueCategory.Soft.id || !isAccessProtected

    private fun Player.publish(queue: PlayerQueueList.Queue) {
        if (queue.category == QueueCategory.Soft.id) {
            val event = PlayerQueueEvents.Soft(this, queue.args, queue.id)
            eventBus.publish(event)
            return
        }
        publishProtected(queue)
    }

    private fun Player.publishProtected(queue: PlayerQueueList.Queue) {
        val event = PlayerQueueEvents.Protected(queue.args, queue.id)
        protectedAccess.launch(this) { eventBus.publish(this, event) }
    }

    private fun Player.publishExpiredWeakQueues() {
        if (weakQueueList.isEmpty) return
        val before = snapshot(weakQueueList)
        var pass = 0
        while (weakQueueList.isNotEmpty) {
            if (++pass > MAX_PASSES) {
                PlayerQueueSpin.report(this, pass)
                break
            }
            var processedNone = true

            val iterator = weakQueueList.iterator() ?: break
            while (iterator.hasNext()) {
                val queue = iterator.next()

                if (queue.processedCycle != currentMapClock) {
                    queue.processedCycle = currentMapClock
                    val held = queue.heldCycle == currentMapClock
                    if (counts(queue, held, pass, before)) queue.remainingCycles--
                }

                if (queue.remainingCycles > 0) {
                    continue
                }

                if (!isAccessProtected) {
                    processedNone = false
                    iterator.remove()
                    withHold(weakQueueList, queue, before) { publishProtected(queue) }
                }
            }
            iterator.cleanUp()

            // The weak list's own size (it read queueList.size: rsmod-backlog#1224).
            if (processedNone || queueList.size == 1) { // MUTANT: #1224 revert
                break
            }
        }
    }

    private companion object {
        /** Passes over one player's queue list per tick before [PlayerQueueSpin] cuts it off. */
        const val MAX_PASSES = 32
    }
}

/** One player's queues still running after [PlayerQueueProcessor]'s pass cap: a requeue loop, cut off. */
public object PlayerQueueSpin {
    @Volatile public var count: Int = 0
    @Volatile private var logged = false

    public fun report(player: Player, passes: Int) {
        count++
        if (!logged) {
            logged = true
            System.err.println(
                "[WARN] PLAYER-QUEUE-SPIN: a player still had ${player.queueList.size} queues " +
                    "(${player.weakQueueList.size} weak) after $passes passes this tick: cut off until next tick"
            )
        }
    }
}
