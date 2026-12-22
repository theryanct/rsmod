package org.rsmod.api.game.process.npc

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.queues
import org.rsmod.api.config.refs.stats
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.hit.queueImpactHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.script.onNpcTimer
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.factory.npcTypeFactory
import org.rsmod.api.testing.factory.timerTypeFactory
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * rsmod-backlog#1390 (release run 50683386071, RfdFinaleAgrithTest): Agrith-Na-Na left the world during its own turn of
 * the tick, and the rest of its turn still ran: its attack queued a hit on the player from an npc with no slot, and
 * `Hitmark.fromNpcSource` threw (`sourceSlot=-1`). An npc that left the world does nothing more (as OSRS, where a removed
 * npc is gone at once), and a hit from it is dropped, not built.
 */
class NpcGoneMidTickTest {
    /** Its queue takes it out of the world; its timer, due the same tick and run after queues, must not run. */
    @Test
    fun GameTestState.`an npc that leaves the world in its own turn does nothing more that tick`() =
        runInjectedGameTest(GoneState::class, GoneModule, GoneScript::class) { state ->
            val npc = spawnNpc(CoordGrid(0, 50, 50, 0, 0), man)
            npc.queue(queues.generic_queue5, 1)
            npc.timer(TIMER, cycles = 1)
            advance(ticks = 1)
            check(!npc.isSlotAssigned) { "the queue should have removed it: $npc" }
            check(state.timerRuns == 0) { "its timer ran ${state.timerRuns} time(s) after it left the world" }
        }

    /** A hit from an npc that already left the world: dropped (no crash, no damage). */
    @Test
    fun GameTestState.`a hit from an npc that left the world is dropped`() =
        runGameTest(PlayerHitScript::class) {
            val npc = spawnNpc(CoordGrid(0, 50, 50, 0, 0), man)
            player.placeAt(npc.coords.translateZ(1))
            player.setCurrentLevel(stats.hitpoints, 10)
            val before = player.hitpoints
            npcRepo.del(npc, Int.MAX_VALUE)
            check(!npc.isSlotAssigned)
            val hit = player.queueHit(npc, delay = 1, HitType.Melee, damage = 5)
            check(hit.damage == 0) { "the hit was not dropped: $hit" }
            advance(ticks = 2)
            check(player.hitpoints == before) { "hitpoints ${player.hitpoints}, before $before" }
        }

    /** A hit on another npc from an npc that already left the world: dropped too (npc-on-npc). */
    @Test
    fun GameTestState.`an npc's hit on an npc, from an npc that left the world, is dropped`() =
        runGameTest(NpcHitScript::class) {
            val npc = spawnNpc(CoordGrid(0, 50, 50, 0, 0), man)
            val victim = spawnNpc(CoordGrid(0, 50, 52, 0, 0), man)
            npcRepo.del(npc, Int.MAX_VALUE)
            check(!npc.isSlotAssigned)
            val hit = victim.queueHit(npc, delay = 1, HitType.Melee, damage = 5, modifier = NoModifier)
            check(hit.damage == 0) { "the hit was not dropped: $hit" }
            advance(ticks = 2)
            check(victim.hitpoints == 7) { "victim hitpoints ${victim.hitpoints}, before 7" }
        }

    /**
     * A ranged hit queued while the npc was in the world still lands after it leaves (OSRS: a
     * projectile in the air lands). A melee one doesn't: StandardPlayerHitProcessor.isValid drops a
     * melee hit whose npc can no longer be found (main's rule, unchanged; the case below).
     */
    @Test
    fun GameTestState.`a ranged hit queued before the npc left the world still lands`() =
        runGameTest(PlayerHitScript::class) {
            val npc = spawnNpc(CoordGrid(0, 50, 50, 0, 0), man)
            player.placeAt(npc.coords.translateZ(1))
            player.setCurrentLevel(stats.hitpoints, 10)
            val before = player.hitpoints
            player.queueHit(npc, delay = 2, HitType.Ranged, damage = 5)
            npcRepo.del(npc, Int.MAX_VALUE)
            check(!npc.isSlotAssigned)
            advance(ticks = 3)
            check(player.hitpoints == before - 5) { "hitpoints ${player.hitpoints}, before $before: the hit didn't land" }
        }

    /** A melee hit from an npc that left the world before it lands: dropped at impact (main's isValid). */
    @Test
    fun GameTestState.`a melee hit queued before the npc left the world doesn't land`() =
        runGameTest(PlayerHitScript::class) {
            val npc = spawnNpc(CoordGrid(0, 50, 50, 0, 0), man)
            player.placeAt(npc.coords.translateZ(1))
            player.setCurrentLevel(stats.hitpoints, 10)
            val before = player.hitpoints
            player.queueHit(npc, delay = 2, HitType.Melee, damage = 5)
            npcRepo.del(npc, Int.MAX_VALUE)
            check(!npc.isSlotAssigned)
            advance(ticks = 3)
            check(player.hitpoints == before) { "hitpoints ${player.hitpoints}, before $before: the melee hit landed" }
        }

    /** A ranged impact hit, whose hit is built at impact from the builder made when queued: lands too. */
    @Test
    fun GameTestState.`a ranged impact hit queued before the npc left the world still lands`() =
        runGameTest(PlayerHitScript::class) {
            val npc = spawnNpc(CoordGrid(0, 50, 50, 0, 0), man)
            player.placeAt(npc.coords.translateZ(1))
            player.setCurrentLevel(stats.hitpoints, 10)
            val before = player.hitpoints
            player.queueImpactHit(npc, delay = 2, HitType.Ranged, damage = 5)
            npcRepo.del(npc, Int.MAX_VALUE)
            check(!npc.isSlotAssigned)
            advance(ticks = 3)
            check(player.hitpoints == before - 5) { "hitpoints ${player.hitpoints}, before $before: the hit didn't land" }
        }

    private object NoModifier : NpcHitModifier {
        override fun HitBuilder.modify(target: Npc) {}
    }

    private class GoneScript @Inject constructor(private val state: GoneState, private val npcRepo: NpcRepository) :
        PluginScript() {
        override fun ScriptContext.startup() {
            onNpcQueue(queues.generic_queue5) { npcRepo.del(npc, Int.MAX_VALUE) }
            onNpcTimer(TIMER) { state.timerRuns++ }
        }
    }

    private object GoneModule : AbstractModule() {
        override fun configure() {
            bind(GoneState::class.java).`in`(Scopes.SINGLETON)
        }
    }

    private class GoneState(var timerRuns: Int = 0)

    private companion object {
        val TIMER = timerTypeFactory.create(id = 99_101)

        val man =
            npcTypeFactory.create {
                name = "Man"
                op[1] = "Attack"
                size = 1
                hitpoints = 7
                defaultMode = NpcMode.None
            }
    }
}
