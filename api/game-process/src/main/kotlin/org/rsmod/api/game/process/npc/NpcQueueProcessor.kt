package org.rsmod.api.game.process.npc

import jakarta.inject.Inject
import org.rsmod.api.npc.access.StandardNpcAccessLauncher
import org.rsmod.api.npc.events.NpcQueueEvents
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.queue.NpcQueueList
import org.rsmod.game.type.npc.UnpackedNpcType

public class NpcQueueProcessor
@Inject
constructor(private val eventBus: EventBus, private val accessLauncher: StandardNpcAccessLauncher) {
    public fun process(npc: Npc) {
        npc.publishExpiredQueues()
    }

    private fun Npc.publishExpiredQueues() {
        if (queueList.isEmpty) return
        // The entries queued before this npc's turn: anything else was queued by a handler below.
        val before = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<NpcQueueList.Queue, Boolean>())
        queueList.iterator()?.let { start ->
            while (start.hasNext()) before += start.next()
            start.cleanUp()
        }
        var pass = 0
        while (queueList.isNotEmpty) {
            if (++pass > MAX_PASSES) {
                // Safety net: never hang the game thread on one npc's queues; the rest wait a tick.
                NpcQueueSpin.report(this, pass)
                break
            }
            var processedNone = true

            val iterator = queueList.iterator() ?: break
            while (iterator.hasNext()) {
                val queue = iterator.next()

                if (queue.processedCycle != currentMapClock) {
                    queue.processedCycle = currentMapClock
                    // The first pass keeps the OSRS "speed-up" quirk (an entry a handler appends
                    // behind the iterator is counted down and can run this tick). On later passes an
                    // entry a handler queued this tick waits for the next tick (a delay of 0 still runs
                    // now): counting it down there re-ran a 1-tick self-requeue inside the same tick,
                    // forever while any other entry was pending (Zulrah beside her queued hits,
                    // CI 48169149068).
                    // Held entries wait for the next tick even on the first pass (NpcQueueList.add):
                    // a self-requeue, and anything an entry added this tick adds in turn. The quirk is
                    // kept one level deep (a hit's death queue). Without it two 1-tick re-queuers on
                    // one npc (self or A<->B) re-ran each other forever there (a boss special's step
                    // beside its deferred retaliation, CI 49340311127 hung 43 min).
                    val held = queue.heldCycle == currentMapClock
                    if (!held && (pass == 1 || queue in before || queue.remainingCycles <= 0)) queue.remainingCycles--
                }

                if (queue.remainingCycles > 0) {
                    continue
                }

                if (!isBusy) {
                    processedNone = false
                    iterator.remove()
                    queueList.holdId = queue.id
                    queueList.holdCycle = currentMapClock
                    queueList.holdAll = queue !in before
                    try {
                        publishEvent(queue)
                    } finally {
                        queueList.holdId = -1
                        queueList.holdAll = false
                    }
                }
            }
            iterator.cleanUp()

            if (processedNone || queueList.size == 1) {
                break
            }
        }
    }

    private companion object {
        /** Passes over one npc's queues per tick before [NpcQueueSpin] cuts it off. */
        const val MAX_PASSES = 32
    }

    private fun Npc.publishEvent(queue: NpcQueueList.Queue, type: UnpackedNpcType = visType) {
        val packedType = EventBus.composeLongKey(type.id, queue.id)
        val typeTrigger = eventBus.suspend[NpcQueueEvents.Type::class.java, packedType]
        if (typeTrigger != null) {
            val event = NpcQueueEvents.Type(this, queue.args, queue.id)
            accessLauncher.launch(this) { typeTrigger(event) }
            return
        }

        if (type.contentGroup != -1) {
            val packedContentGroup = EventBus.composeLongKey(type.contentGroup, queue.id)
            val contentTrigger =
                eventBus.suspend[NpcQueueEvents.Content::class.java, packedContentGroup]
            if (contentTrigger != null) {
                val event = NpcQueueEvents.Content(this, queue.args, type.contentGroup, queue.id)
                accessLauncher.launch(this) { contentTrigger(event) }
                return
            }
        }

        if (!eventBus.contains(NpcQueueEvents.Default::class.java, queue.id)) {
            // Nothing handles this queue (no type, content or default trigger): the entry is
            // dropped. A queued hit with no NpcHitScript did exactly this, silently (2026-11-30).
            UnhandledNpcQueues.report(this, queue.id)
            return
        }
        val event = NpcQueueEvents.Default(this, queue.args, queue.id)
        accessLauncher.launch(this) { eventBus.publish(this, event) }
    }
}

/**
 * An npc queue entry that no script handles. Live: logged once per queue id. Tests set [strict]
 * (GameTestState) so it fails the test instead of dropping the entry silently.
 */
public object UnhandledNpcQueues {
    /**
     * Per thread: playthroughs (which load the full script set) turn it on; unit tests that load
     * only the scripts under test (no NpcRetaliateScript...) leave it off, so parallel tests don't leak.
     */
    private val strictFlag = ThreadLocal.withInitial { false }
    public var strict: Boolean
        get() = strictFlag.get()
        set(value) = strictFlag.set(value)
    private val logged = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()

    public fun report(npc: Npc, queueId: Int) {
        val what = "npc queue $queueId on ${npc.visType.internalName ?: npc.visType.id} has no handler (entry dropped)"
        check(!strict) { "UNHANDLED-QUEUE: $what: load the script that handles it (e.g. NpcHitScript for hits)" }
        if (logged.add(queueId)) System.err.println("[WARN] UNHANDLED-QUEUE: $what")
    }
}

/** One npc's queues still running after [NpcQueueProcessor]'s pass cap: a requeue loop, cut off. */
public object NpcQueueSpin {
    @Volatile public var count: Int = 0
    private val logged = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()

    public fun report(npc: Npc, passes: Int) {
        count++
        if (logged.add(npc.visType.id)) {
            System.err.println(
                "[WARN] NPC-QUEUE-SPIN: ${npc.visType.internalName ?: npc.visType.id} still had " +
                    "${npc.queueList.size} queues after $passes passes this tick: cut off until next tick"
            )
        }
    }
}
