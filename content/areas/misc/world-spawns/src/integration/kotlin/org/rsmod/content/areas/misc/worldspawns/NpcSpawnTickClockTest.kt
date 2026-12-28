package org.rsmod.content.areas.misc.worldspawns

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.queues
import org.rsmod.api.config.refs.varps
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * rsmod-backlog#1606: an npc added during npcMain (a script's turn: a queue, a timer, a boss calling its healers) had no
 * map clock until the next tick's npcPreTick (-1). If it stepped on that tick, its step's lastMovement was -1, so it
 * didn't count as moved: npcPostTick skipped its zone change and the step sent to clients (who then drew it a tile off).
 * If it attacked on that tick, NvPCombat set its next attack from -1, so it attacked again the very next tick.
 * An npc added in a player's input (phase 4, also before npcMain) had the same -1: Agrith-Na-Na, whom the RFD finale adds
 * on a dialogue's continue. NpcRegistry.add now gives it this tick's clock. Both cases add the npc from another npc's
 * queue, which runs in npcMain; the added npc takes a later slot, so its own turn comes later in the same npcMain.
 *
 * Off the map (no terrain): each case allocates its own zones' collision.
 */
@Execution(ExecutionMode.SAME_THREAD)
class NpcSpawnTickClockTest {
    /** Its first step, on its spawn tick, is sent to clients and moves it into the next zone. */
    @Test
    fun GameTestState.`an npc added in npcMain that steps on its spawn tick is sent and changes zone`() =
        runInjectedGameTest(State::class, SpawnModule, *SCRIPTS) { state ->
            for (dx in -8..16 step 8) allocZoneCollision(WALK_FROM.translate(dx, 0))
            // A player in their map square (off the path): with none near, region sleep (NpcMainProcess) skips the
            // host's queues, and the npc is never added.
            player.placeAt(WALK_FROM.translate(0, 3))
            val type = type("man")
            state.plan = Plan.Walk(type, WALK_FROM, WALK_TO)
            val host = spawnNpc(WALK_FROM.translate(-4, 0), type)
            host.queue(queues.generic_queue5, 1)
            // The queue fires within a few ticks; each check below reads the end of the tick it was added on.
            advanceUntil({ state.added != null }, timeoutTicks = 5) { "the host's queue never added the npc" }
            val npc = checkNotNull(state.added)
            check(state.addedAt == mapClock.cycle - 1) { "added at ${state.addedAt}, clock now ${mapClock.cycle}" }
            check(npc.coords == WALK_TO) { "it didn't step on its spawn tick: at ${npc.coords}, not $WALK_TO" }
            check(ZoneKey.from(WALK_FROM) != ZoneKey.from(WALK_TO)) { "the step doesn't cross a zone" }
            check(Observed.walks == listOf(1 to 0)) { "steps sent to clients: ${Observed.walks}, not one walk (1, 0)" }
            check(npc in npcRepo.findAll(WALK_TO).toList()) { "the tile lookup doesn't find it on $WALK_TO" }
            check(npc !in npcRepo.findAll(ZoneKey.from(WALK_FROM)).toList()) { "still listed in its spawn zone" }
        }

    /** One that attacks on its spawn tick attacks again a full attack rate later, not on the next tick. */
    @Test
    fun GameTestState.`an npc added in npcMain that attacks on its spawn tick waits its attack rate`() =
        runInjectedGameTest(State::class, SpawnModule, *SCRIPTS) { state ->
            for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(FIGHT_AT.translate(dx, dz))
            player.placeAt(FIGHT_AT)
            // Auto Retaliate off: only the npc fights.
            player.setVarp(varps.option_nodef, 1)
            // Past any combat delay of a fresh map clock (WikiAggressionTest's HUNT_TICKS note).
            advance(ticks = 20)
            val type = type("man")
            val rate = checkNotNull(type.paramOrNull(params.attackrate)) { "man has no attack rate" }
            check(rate >= 2) { "man's attack rate $rate can't tell a full rate from the next tick" }
            state.plan = Plan.Attack(type, FIGHT_AT.translate(1, 0), player)
            val host = spawnNpc(FIGHT_AT.translate(-4, 0), type)
            host.queue(queues.generic_queue5, 1)
            advanceUntil({ state.attacks.size >= 2 }, timeoutTicks = rate * 3) {
                "attacks ${state.attacks} (added at ${state.addedAt}, rate $rate)"
            }
            val npc = checkNotNull(state.added)
            check(state.attacks.all { it.first == npc }) { "an attack from another npc: ${state.attacks}" }
            val (first, second) = state.attacks.take(2).map { it.second }
            check(first == state.addedAt) { "its first attack was at $first, not on its spawn tick ${state.addedAt}" }
            check(second - first == rate) { "second attack ${second - first} tick(s) after the first, not its rate $rate" }
        }

    private fun GameTestState.type(name: String): UnpackedNpcType =
        cacheTypes.npcs.values.first { it.internalName == name }

    sealed interface Plan {
        val type: UnpackedNpcType

        class Walk(override val type: UnpackedNpcType, val from: CoordGrid, val to: CoordGrid) : Plan

        class Attack(override val type: UnpackedNpcType, val at: CoordGrid, val target: Player) : Plan
    }

    class State {
        var plan: Plan? = null
        var added: Npc? = null
        var addedAt: Int = -1
        val attacks = ArrayList<Pair<Npc, Int>>()
    }

    /** The host's queue adds the npc in npcMain: steps it, or sets it on the player. */
    class SpawnScript
    @Inject
    constructor(
        private val state: State,
        private val npcRepo: NpcRepository,
        private val clock: MapClock,
        private val interactions: AiPlayerInteractions,
    ) : PluginScript() {
        override fun ScriptContext.startup() {
            onNpcQueue(queues.generic_queue5) {
                val plan = checkNotNull(state.plan)
                val spawnAt =
                    when (plan) {
                        is Plan.Walk -> plan.from
                        is Plan.Attack -> plan.at
                    }
                val added = Npc(plan.type, spawnAt)
                Observed.walks.clear()
                added.infoProtocol = Observed
                npcRepo.add(added, 500)
                state.added = added
                state.addedAt = clock.cycle
                when (plan) {
                    is Plan.Walk -> added.walk(plan.to)
                    is Plan.Attack -> added.opPlayer2(plan.target, interactions)
                }
            }
            onEvent<NpcAttackHitEvent> { state.attacks += npc to clock.cycle }
        }
    }

    /** A client that sees the npc and records the steps it is sent. */
    object Observed : NpcInfoProtocol by NoopNpcInfo {
        val walks = ArrayList<Pair<Int, Int>>()

        override fun walk(deltaX: Int, deltaZ: Int) {
            walks += deltaX to deltaZ
        }

        override fun isActive(): Boolean = true
    }

    private object SpawnModule : AbstractModule() {
        override fun configure() {
            bind(State::class.java).`in`(Scopes.SINGLETON)
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
        }
    }

    private companion object {
        /** A zone's east edge (x 6407 = 8 * 800 + 7), so one step east is in the next zone. */
        val WALK_FROM = CoordGrid(6407, 6420)
        val WALK_TO = WALK_FROM.translate(1, 0)

        val FIGHT_AT = CoordGrid(6420, 6460)

        @Suppress("UNCHECKED_CAST")
        val NVP_COMBAT =
            Class.forName("org.rsmod.api.combat.scripts.NvPCombatScript").kotlin
                as kotlin.reflect.KClass<out PluginScript>

        val SCRIPTS =
            arrayOf(
                SpawnScript::class,
                NVP_COMBAT,
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
                PlayerHitScript::class,
            )
    }
}
