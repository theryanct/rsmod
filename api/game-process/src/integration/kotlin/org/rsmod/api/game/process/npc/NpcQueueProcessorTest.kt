package org.rsmod.api.game.process.npc

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.queues
import org.rsmod.api.combat.commons.npc.queueCombatRetaliate
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.game.process.npc.NpcQueueSpin
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.factory.npcTypeFactory
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

class NpcQueueProcessorTest {
    @Test
    fun GameTestState.`no death queue speed-up if last hit kills npc`() =
        runGameTest(NpcHitScript::class, NpcDeathScript::class) {
            val npc = spawnNpc(CoordGrid(0, 50, 50, 0, 0), man)
            player.placeAt(npc.coords.translateZ(1))

            npc.queueCombatRetaliate(player, delay = 1)
            npc.queueHit(player, delay = 1, HitType.Melee, damage = 5)
            npc.queueHit(player, delay = 1, HitType.Melee, damage = 7)

            // Though the npc has 0 hitpoints in this upcoming cycle, the death script is queued for
            // the cycle after it. This means the npc is not yet delayed from the death sequence.
            advance(ticks = 1)
            check(npc.hitpoints == 0)
            assertFalse(npc.isDelayed)

            // The death sequence will be invoked during this cycle; the npc should be delayed.
            advance(ticks = 1)
            assertTrue(npc.isDelayed)

            advanceUntil(npc::isNotDelayed)
            assertEquals(NpcMode.None, npc.mode)
            assertFalse(npc.isSlotAssigned)
        }

    @Test
    fun GameTestState.`trigger death queue speed-up if first hit kills npc`() =
        runGameTest(NpcHitScript::class, NpcDeathScript::class) {
            val npc = spawnNpc(CoordGrid(0, 50, 50, 0, 0), man)
            player.placeAt(npc.coords.translateZ(1))

            npc.queueCombatRetaliate(player, delay = 1)
            npc.queueHit(player, delay = 1, HitType.Melee, damage = 7)
            npc.queueHit(player, delay = 1, HitType.Melee, damage = 5)

            // On the next cycle (advance by 1), both hits (7 and 5 damage) are processed.
            // The 7 damage hit reduces the npc's hitpoints to 0 and queues the death sequence.
            // Because the death queue is added at the end of the list, and the queue that submitted
            // it was not the last in the list, the death queue ends up being processed in the same
            // cycle - after the remaining queues - instead of waiting for the next cycle.
            // This is the "speed-up" bug/quirk, where (death) queues are triggered sooner than they
            // normally would.
            advance(ticks = 1)
            check(npc.hitpoints == 0)
            check(!npc.hasMovedPreviousCycle)

            // If death queue script was triggered, the npc should now be delayed.
            assertTrue(npc.isDelayed)
            assertEquals(NpcMode.None, npc.mode)
        }

    /**
     * A handler that re-queues its own queue with a 1-tick delay (a boss fight's tick) while another
     * entry is pending ran again and again inside one tick and hung the game thread (Zulrah beside
     * her queued hits, CI 48169149068; Skotizo's tick has the same shape). It must run once a tick.
     */
    @Test
    fun GameTestState.`a self-requeued queue runs once a tick beside a pending queue`() =
        runInjectedGameTest(RequeueState::class, RequeueModule, RequeueScript::class) { state ->
            val npc = spawnNpc(CoordGrid(0, 50, 50, 0, 0), man)
            val spinsBefore = NpcQueueSpin.count
            npc.queue(queues.generic_queue2, 100)
            npc.queue(queues.generic_queue1, 1)
            repeat(5) { advance(ticks = 1) }
            check(state.runs == 5) { "runs over 5 ticks: ${state.runs}" }
            check(NpcQueueSpin.count == spinsBefore) { "the pass cap was hit" }
        }

    /**
     * Two handlers that each re-queue their own queue for 1 tick, on one npc: on the first pass each
     * appended entry was counted down and run behind the other's, forever in one tick (a boss
     * special's step beside its deferred retaliation, CI 49340311127 hung 43 minutes). Each must run
     * once a tick. Hang guard: past [SPIN_GUARD] runs in one tick a handler stops re-queuing, so a
     * regression fails here instead of hanging CI.
     */
    @Test
    fun GameTestState.`two self-requeued queues on one npc each run once a tick`() =
        runInjectedGameTest(RequeueState::class, RequeueModule, RequeueScript::class, TwinScript::class) { state ->
            val npc = spawnNpc(CoordGrid(0, 50, 50, 0, 0), man)
            npc.queue(queues.generic_queue1, 1)
            npc.queue(queues.generic_queue2, 1)
            repeat(5) { advance(ticks = 1) }
            check(state.maxInTick <= 1) { "a self-requeue ran ${state.maxInTick} times in one tick" }
            check(state.runs == 5 && state.twinRuns == 5) { "runs over 5 ticks: ${state.runs} and ${state.twinRuns}" }
        }

    /**
     * Two queues that re-queue each other (A adds B, B adds A), both pending: the same loop as two
     * self-requeuers. The speed-up quirk keeps one level (an entry a start-of-tick handler adds still
     * runs this tick, like a hit's death queue), so each runs twice a tick, never more.
     */
    @Test
    fun GameTestState.`two queues re-queuing each other run a bounded number of times a tick`() =
        runInjectedGameTest(RequeueState::class, RequeueModule, CrossScript::class) { state ->
            val npc = spawnNpc(CoordGrid(0, 50, 50, 0, 0), man)
            npc.queue(queues.generic_queue3, 1)
            npc.queue(queues.generic_queue4, 1)
            repeat(5) { advance(ticks = 1) }
            check(state.maxInTick <= 2) { "a cross re-queue ran ${state.maxInTick} times in one tick" }
            check(state.runs == 10 && state.twinRuns == 10) { "runs over 5 ticks: ${state.runs} and ${state.twinRuns}" }
        }

    /**
     * rsmod-backlog#1225 through the processor: a handler (generic_queue8; NpcGoneMidTickTest has 5) clears the queue whose entry is next in the
     * same pass (generic_queue6), as a boss's hit hook calls off his death. The cleared entry must not run, the entry
     * after it must, and the list must end empty and still take entries. On the old iterator the cleared entry ran and
     * the size was counted off twice (a check threw on the entry after it).
     */
    @Test
    fun GameTestState.`an entry a handler clears before its turn does not run`() =
        runInjectedGameTest(RequeueState::class, RequeueModule, ClearScript::class) { state ->
            val npc = spawnNpc(CoordGrid(0, 50, 50, 0, 0), man)
            npc.queue(queues.generic_queue8, 1)
            npc.queue(queues.generic_queue6, 1)
            npc.queue(queues.generic_queue7, 1)
            advance(ticks = 1)
            check(state.runs == 0) { "the cleared entry ran ${state.runs} time(s)" }
            check(state.twinRuns == 1) { "the entry after it ran ${state.twinRuns} time(s), want 1" }
            check(npc.queueList.isEmpty && npc.queueList.size == 0) { "left: ${npc.queueList}" }
            npc.queue(queues.generic_queue7, 1)
            advance(ticks = 1)
            check(state.twinRuns == 2) { "a new entry after the clear ran ${state.twinRuns - 1} time(s), want 1" }
        }

    private class ClearScript @Inject constructor(private val state: RequeueState) : PluginScript() {
        override fun ScriptContext.startup() {
            onNpcQueue(queues.generic_queue8) { npc.clearQueue(queues.generic_queue6) }
            onNpcQueue(queues.generic_queue6) { state.runs++ }
            onNpcQueue(queues.generic_queue7) { state.twinRuns++ }
        }
    }

    private class CrossScript @Inject constructor(private val state: RequeueState) : PluginScript() {
        override fun ScriptContext.startup() {
            onNpcQueue(queues.generic_queue3) {
                state.runs++
                if (state.count(0, mapClock)) npc.queue(queues.generic_queue4, 1)
            }
            onNpcQueue(queues.generic_queue4) {
                state.twinRuns++
                if (state.count(1, mapClock)) npc.queue(queues.generic_queue3, 1)
            }
        }
    }

    private class RequeueScript @Inject constructor(private val state: RequeueState) : PluginScript() {
        override fun ScriptContext.startup() {
            onNpcQueue(queues.generic_queue1) {
                state.runs++
                if (state.count(0, mapClock)) npc.queue(queues.generic_queue1, 1)
            }
        }
    }

    private class TwinScript @Inject constructor(private val state: RequeueState) : PluginScript() {
        override fun ScriptContext.startup() {
            onNpcQueue(queues.generic_queue2) {
                state.twinRuns++
                if (state.count(1, mapClock)) npc.queue(queues.generic_queue2, 1)
            }
        }
    }

    private object RequeueModule : AbstractModule() {
        override fun configure() {
            bind(RequeueState::class.java).`in`(Scopes.SINGLETON)
        }
    }

    private class RequeueState(var runs: Int = 0, var twinRuns: Int = 0) {
        /** The most runs any one handler had in a single tick. */
        var maxInTick = 0
        private val tick = intArrayOf(-1, -1)
        private val inTick = intArrayOf(0, 0)

        /** Counts handler [h]'s run in [cycle]; false (stop re-queuing) past [SPIN_GUARD] in one tick. */
        fun count(h: Int, cycle: Int): Boolean {
            if (cycle != tick[h]) {
                tick[h] = cycle
                inTick[h] = 0
            }
            inTick[h]++
            maxInTick = maxOf(maxInTick, inTick[h])
            return inTick[h] <= SPIN_GUARD
        }
    }

    private companion object {
        /** Runs of one handler in one tick past which the twin test stops re-queuing (hang guard). */
        const val SPIN_GUARD = 10

        private val man =
            npcTypeFactory.create {
                name = "Man"
                op[1] = "Attack"
                size = 1
                hitpoints = 7
                defaultMode = NpcMode.None
            }
    }
}
