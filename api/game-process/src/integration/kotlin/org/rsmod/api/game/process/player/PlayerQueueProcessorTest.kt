package org.rsmod.api.game.process.player

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.rsmod.api.combat.commons.npc.queueCombatRetaliate
import org.rsmod.api.combat.commons.player.queueCombatRetaliate
import org.rsmod.api.config.refs.queues
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.script.onPlayerQueue
import org.rsmod.api.script.onPlayerSoftQueue
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.factory.npcTypeFactory
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

class PlayerQueueProcessorTest {
    @Test
    fun GameTestState.`no death queue speed-up if last hit kills player`() =
        runGameTest(PlayerHitScript::class, PlayerDeathScript::class) {
            val npc = spawnNpc(CoordGrid(0, 50, 50, 0, 0), man)
            player.placeAt(npc.coords.translateZ(1))
            player.setCurrentLevel(stats.hitpoints, 7)

            player.queueCombatRetaliate(npc, delay = 1)
            player.queueHit(npc, delay = 1, HitType.Typeless, damage = 5)
            player.queueHit(npc, delay = 1, HitType.Typeless, damage = 7)

            advance(ticks = 1)
            check(player.hitpoints == 0)
            assertFalse(player.isDelayed)

            advance(ticks = 1)
            assertTrue(player.isDelayed)
        }

    /**
     * The last hit kills while another (long) queue is still pending: the death queue it adds waits
     * for the next tick, as when the last hit is the only entry left (the test above). On main the
     * loop's second pass counted the death queue down in the same tick whenever more than one entry
     * remained.
     */
    @Test
    fun GameTestState.`no death queue speed-up if last hit kills player beside a pending queue`() =
        runGameTest(PlayerHitScript::class, PlayerDeathScript::class) {
            val npc = spawnNpc(CoordGrid(0, 50, 50, 0, 0), man)
            player.placeAt(npc.coords.translateZ(1))
            player.setCurrentLevel(stats.hitpoints, 7)

            player.queue(queues.generic_queue10, 100)
            player.queueHit(npc, delay = 1, HitType.Typeless, damage = 7)

            advance(ticks = 1)
            check(player.hitpoints == 0)
            assertFalse(player.isDelayed)

            advance(ticks = 1)
            assertTrue(player.isDelayed)
        }

    @Test
    fun GameTestState.`trigger death queue speed-up if first hit kills player`() =
        runGameTest(PlayerHitScript::class, PlayerDeathScript::class) {
            val npc = spawnNpc(CoordGrid(0, 50, 50, 0, 0), man)
            player.placeAt(npc.coords.translateZ(1))
            player.setCurrentLevel(stats.hitpoints, 7)

            player.queueCombatRetaliate(npc, delay = 1)
            player.queueHit(npc, delay = 1, HitType.Typeless, damage = 7)
            player.queueHit(npc, delay = 1, HitType.Typeless, damage = 5)

            check(player.isNotDelayed)

            // On the next cycle (advance by 1), both hits (7 and 5 damage) are processed.
            // The 7 damage hit reduces the player's hitpoints to 0 and queues the death sequence.
            // Because the death queue is added at the end of the list, and the queue that submitted
            // it was not the last in the list, the death queue ends up being processed in the same
            // cycle - after the remaining queues - instead of waiting for the next cycle.
            // This is the "speed-up" bug/quirk, where (death) queues are triggered sooner than they
            // normally would.
            advance(ticks = 1)
            check(player.hitpoints == 0)
            check(!player.hasMovedPreviousCycle)

            // If death queue script was triggered, the player should now be delayed.
            assertTrue(player.isDelayed)
        }

    /**
     * A soft queue whose handler re-queues itself for 1 tick, beside a pending entry: every pass
     * counted down the new entry and ran it again in the same tick, forever (rsmod-backlog#1223). Each
     * must run once a tick. Hang guard: past [SPIN_GUARD] runs in one tick a handler stops
     * re-queuing, so a regression fails here instead of hanging CI.
     */
    @Test
    fun GameTestState.`a soft self-requeue runs once a tick beside a pending queue`() =
        runInjectedGameTest(RequeueState::class, RequeueModule, SoftRequeueScript::class) { state ->
            player.softQueue(queues.generic_queue1, 1)
            player.softQueue(queues.generic_queue2, 100)
            repeat(5) { advance(ticks = 1) }
            check(state.maxInTick <= 1) { "a soft self-requeue ran ${state.maxInTick} times in one tick" }
            check(state.runs[0] == 5) { "soft self-requeue runs over 5 ticks: ${state.runs[0]}" }
        }

    /** Two soft self-requeuers on one player: each once a tick (same hang guard). */
    @Test
    fun GameTestState.`two soft self-requeues each run once a tick`() =
        runInjectedGameTest(RequeueState::class, RequeueModule, SoftRequeueScript::class) { state ->
            player.softQueue(queues.generic_queue1, 1)
            player.softQueue(queues.generic_queue3, 1)
            repeat(5) { advance(ticks = 1) }
            check(state.maxInTick <= 1) { "a soft self-requeue ran ${state.maxInTick} times in one tick" }
            check(state.runs[0] == 5 && state.runs[1] == 5) { "runs over 5 ticks: ${state.runs.toList()}" }
        }

    /**
     * A normal (protected) queue whose handler re-queues itself without suspending: protection ends
     * with the handler, so it looped like a soft one beside a pending entry.
     */
    @Test
    fun GameTestState.`a protected self-requeue runs once a tick beside a pending queue`() =
        runInjectedGameTest(RequeueState::class, RequeueModule, ProtectedRequeueScript::class) { state ->
            player.queue(queues.generic_queue4, 1)
            player.softQueue(queues.generic_queue7, 100)
            repeat(5) { advance(ticks = 1) }
            check(state.maxInTick <= 1) { "a protected self-requeue ran ${state.maxInTick} times in one tick" }
            check(state.runs[2] == 5) { "protected self-requeue runs over 5 ticks: ${state.runs[2]}" }
        }

    /**
     * A weak queue added by the last weak entry's handler waits for the next tick, as a normal queue
     * added by the last entry does ("no death queue speed-up if last hit kills player"). The weak
     * loop's stop check read the normal list's size, so it ran a second pass and ran the new entry
     * in the same tick (rsmod-backlog#1224).
     */
    @Test
    fun GameTestState.`a weak queue added by the last weak entry waits for the next tick`() =
        runInjectedGameTest(RequeueState::class, RequeueModule, WeakChainScript::class) { state ->
            player.weakQueue(queues.generic_queue5, 1)
            advance(ticks = 1)
            check(state.runs[3] == 1) { "the first weak entry did not run on its tick" }
            check(state.runs[4] == 0) { "the weak entry it added ran in the same tick" }
            advance(ticks = 1)
            check(state.runs[4] == 1) { "the weak entry it added did not run on the next tick" }
        }

    /**
     * A long (accelerate) queue that re-queues itself while logout is pending: the re-queue is held,
     * so it is not accelerated in the tick it was added (on main it ran in that same tick), but
     * logout waits for it (PlayerLogoutProcess holds while any non-discard queue is left) and it runs
     * on the next tick, before the player logs out. Its effect (a reward, say) is not lost. The
     * discard queue behind it makes the iterator visit the re-queue while held.
     */
    @Test
    fun GameTestState.`a self-requeue while logout is pending still runs before logout`() =
        runInjectedGameTest(RequeueState::class, RequeueModule, LogoutRequeueScript::class) { state ->
            player.pendingLogout = true
            player.longQueueAccelerate(queues.generic_queue8, 1)
            player.longQueueDiscard(queues.generic_queue9, 100)
            advance(ticks = 1)
            check(state.runs[5] == 1) { "tick 1: the long queue ran ${state.runs[5]} time(s), want 1 (re-queue held)" }
            check(!player.loggingOut) { "tick 1: logged out with the held re-queue still pending" }
            advance(ticks = 1)
            check(state.runs[5] == 2) { "tick 2: the held re-queue ran ${state.runs[5] - 1} time(s), want 1" }
            var ticks = 0
            while (!player.loggingOut && ticks < LOGOUT_TICKS) {
                advance(ticks = 1)
                ticks++
            }
            check(player.loggingOut) { "never logged out within $LOGOUT_TICKS ticks after the re-queue ran" }
            check(state.runs[5] == 2) { "the long queue ran ${state.runs[5]} time(s) before logout, want 2" }
        }

    /**
     * rsmod-backlog#1613 through the processor: a handler (generic_queue1) clears the queue whose entry is next in the
     * same pass (generic_queue2), as a spared death clears its queue. The cleared entry must not run, the entry after it
     * must, and the list must end empty and still take entries.
     */
    @Test
    fun GameTestState.`a player entry a handler clears before its turn does not run`() =
        runInjectedGameTest(RequeueState::class, RequeueModule, ClearScript::class) { state ->
            player.queue(queues.generic_queue1, 1)
            player.queue(queues.generic_queue2, 1)
            player.queue(queues.generic_queue3, 1)
            advance(ticks = 1)
            check(state.runs[6] == 0) { "the cleared entry ran ${state.runs[6]} time(s)" }
            check(state.runs[7] == 1) { "the entry after it ran ${state.runs[7]} time(s), want 1" }
            check(player.queueList.isEmpty && player.queueList.size == 0) { "left: ${player.queueList}" }
            player.queue(queues.generic_queue3, 1)
            advance(ticks = 1)
            check(state.runs[7] == 2) { "a new entry after the clear ran ${state.runs[7] - 1} time(s), want 1" }
        }

    private class ClearScript @Inject constructor(private val state: RequeueState) : PluginScript() {
        override fun ScriptContext.startup() {
            onPlayerQueue(queues.generic_queue1) { clearQueue(queues.generic_queue2) }
            onPlayerQueue(queues.generic_queue2) { state.runs[6]++ }
            onPlayerQueue(queues.generic_queue3) { state.runs[7]++ }
        }
    }

    private class LogoutRequeueScript @Inject constructor(private val state: RequeueState) : PluginScript() {
        override fun ScriptContext.startup() {
            onPlayerQueue(queues.generic_queue8) {
                state.runs[5]++
                // Re-queue once for a long time: only logout's acceleration can run it soon.
                if (state.runs[5] == 1) player.longQueueAccelerate(queues.generic_queue8, 100)
            }
            onPlayerQueue(queues.generic_queue9) {}
        }
    }

    private class SoftRequeueScript @Inject constructor(private val state: RequeueState) : PluginScript() {
        override fun ScriptContext.startup() {
            onPlayerSoftQueue(queues.generic_queue1) {
                state.runs[0]++
                if (state.count(0, player.currentMapClock)) player.softQueue(queues.generic_queue1, 1)
            }
            onPlayerSoftQueue(queues.generic_queue3) {
                state.runs[1]++
                if (state.count(1, player.currentMapClock)) player.softQueue(queues.generic_queue3, 1)
            }
            onPlayerSoftQueue(queues.generic_queue2) {}
        }
    }

    private class ProtectedRequeueScript @Inject constructor(private val state: RequeueState) : PluginScript() {
        override fun ScriptContext.startup() {
            onPlayerQueue(queues.generic_queue4) {
                state.runs[2]++
                if (state.count(2, player.currentMapClock)) queue(queues.generic_queue4, 1)
            }
            onPlayerSoftQueue(queues.generic_queue7) {}
        }
    }

    private class WeakChainScript @Inject constructor(private val state: RequeueState) : PluginScript() {
        override fun ScriptContext.startup() {
            onPlayerQueue(queues.generic_queue5) {
                state.runs[3]++
                weakQueue(queues.generic_queue6, 1)
            }
            onPlayerQueue(queues.generic_queue6) { state.runs[4]++ }
        }
    }

    private object RequeueModule : AbstractModule() {
        override fun configure() {
            bind(RequeueState::class.java).`in`(Scopes.SINGLETON)
        }
    }

    private class RequeueState {
        val runs = IntArray(8)
        /** The most runs any one handler had in a single tick. */
        var maxInTick = 0
        private val tick = IntArray(3) { -1 }
        private val inTick = IntArray(3)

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
        /** Runs of one handler in one tick past which a test stops re-queuing (hang guard). */
        const val SPIN_GUARD = 10
        const val LOGOUT_TICKS = 10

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
