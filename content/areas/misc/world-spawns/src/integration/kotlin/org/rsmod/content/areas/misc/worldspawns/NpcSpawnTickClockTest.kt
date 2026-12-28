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
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * rsmod-backlog#1606: an npc added during npcMain (a script's turn: a queue, a timer, a boss calling its healers) had no
 * map clock until the next tick's npcPreTick (-1). If it attacked on that tick, NvPCombat set its next attack from -1, so
 * it attacked again the very next tick. An npc added in a player's input (phase 4, also before npcMain) had the same -1:
 * Agrith-Na-Na, whom the RFD finale adds on a dialogue's continue. NpcRegistry.add now gives it this tick's clock. The
 * case adds the npc from another npc's queue, which runs in npcMain; the added npc takes a later slot, so its own turn
 * comes later in the same npcMain.
 *
 * A step on the spawn tick (its zone change and the walk sent to clients) is read from the code, not tested here: a
 * plain npc's own wander mode replaces a route given on its spawn tick (the paper, rsmod-backlog#1606).
 *
 * Off the map (no terrain): the case allocates its own zones' collision.
 */
@Execution(ExecutionMode.SAME_THREAD)
class NpcSpawnTickClockTest {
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
            state.plan = Plan(type, FIGHT_AT.translate(1, 0), player)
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

    class Plan(val type: UnpackedNpcType, val at: CoordGrid, val target: Player)

    class State {
        var plan: Plan? = null
        var added: Npc? = null
        var addedAt: Int = -1
        val attacks = ArrayList<Pair<Npc, Int>>()
    }

    /** The host's queue adds the npc in npcMain and sets it on the player. */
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
                val added = Npc(plan.type, plan.at)
                npcRepo.add(added, 500)
                state.added = added
                state.addedAt = clock.cycle
                added.opPlayer2(plan.target, interactions)
            }
            onEvent<NpcAttackHitEvent> { state.attacks += npc to clock.cycle }
        }
    }

    private object SpawnModule : AbstractModule() {
        override fun configure() {
            bind(State::class.java).`in`(Scopes.SINGLETON)
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
        }
    }

    private companion object {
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
