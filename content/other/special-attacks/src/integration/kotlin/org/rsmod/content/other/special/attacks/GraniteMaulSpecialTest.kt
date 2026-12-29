package org.rsmod.content.other.special.attacks

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import com.google.inject.multibindings.Multibinder
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.specials.SpecialAttack
import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.api.specials.SpecialAttackRegistry
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.other.special.attacks.melee.GraniteMaulSpecialAttack
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.interact.InteractionNpcOp
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.WeaponCategory
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Granite maul's Quick Smash (GraniteMaulSpecialAttack) in a real fight, activated through the
 * special registry as the combat tab's special bar does (the tab, not this test, takes the energy):
 * while the attack delay from a normal hit is still running, the special hits the target at once
 * and leaves the delay unchanged. With no attack target it does nothing.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GraniteMaulSpecialTest {
    class Deps @Inject constructor(val specials: SpecialAttackRegistry)

    @Test
    fun GameTestState.`every granite maul is an instant special`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            for (name in MAULS) {
                val obj = state.cacheTypes.objs.values.first { it.internalName == name }
                assertTrue(deps.specials[InvObj(obj)] is SpecialAttack.Instant, "$name: not instant")
            }
        }
    }

    @Test
    fun GameTestState.`quick smash hits at once during the attack delay and keeps the delay`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val npc = setUp(state, "granite_maul")
            npc.baseHitpointsLvl = 2000
            npc.hitpoints = 2000
            varp(state, "sa_attack", 0)
            val maul = state.cacheTypes.objs.values.first { it.internalName == "granite_maul" }
            val special = deps.specials[InvObj(maul)] as SpecialAttack.Instant
            player.opNpc2(npc)
            var smashed = false
            for (attempt in 1..10) {
                // A normal attack starts the delay; let its hit land first.
                advanceUntil({ player.actionDelay > player.currentMapClock + 2 }, timeoutTicks = 12) {
                    "no normal attack (attempt $attempt)"
                }
                advance(ticks = 2)
                check(player.actionDelay > player.currentMapClock + 1) { "the delay ran out too soon" }
                val delay = player.actionDelay
                val hp = npc.hitpoints
                var activated = false
                player.withProtectedAccess { activated = with(special.special) { activate() } }
                assertTrue(activated, "Quick Smash activated (attempt $attempt)")
                assertEquals(delay, player.actionDelay, "no attack cooldown from the special")
                advance(ticks = 1)
                assertTrue(player.actionDelay >= player.currentMapClock, "still within the normal delay")
                if (npc.hitpoints < hp) {
                    smashed = true
                    break
                }
            }
            assertTrue(smashed, "no damaging Quick Smash in 10 tries")
        }
    }

    @Test
    fun GameTestState.`quick smash with no attack target does nothing`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            setUp(state, "granite_maul")
            val maul = state.cacheTypes.objs.values.first { it.internalName == "granite_maul" }
            val special = deps.specials[InvObj(maul)] as SpecialAttack.Instant
            var activated = true
            player.withProtectedAccess { activated = with(special.special) { activate() } }
            assertFalse(activated, "no target: not activated")
        }
    }

    // A flying npc (api/combat FlyingMelee, the Wiki's `flying` attribute in npc_attributes.tsv): "Cannot be damaged
    // with melee attacks, except for halberds" (Wiki "Monster attribute"); the Aviansie and Kree'arra pages add
    // salamanders. Flight Kilisa, Kree'arra's melee bodyguard, is one.

    @Test
    fun GameTestState.`a flying npc refuses a melee weapon at no cost, and a halberd hits it`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val npc = setUp(state, "granite_maul", npc = FLYING)
            val energy = energy(state)
            player.opNpc2(npc)
            var told = false
            repeat(REFUSAL_TICKS) {
                advance(ticks = 1)
                if (!told) told = runCatching { assertMessageSent(FLYING_MESSAGE) }.isSuccess
                assertTrue(player.actionDelay <= player.currentMapClock, "a refused attack set the attack delay")
            }
            assertTrue(told, "no '$FLYING_MESSAGE' in $REFUSAL_TICKS ticks")
            assertEquals(200, npc.hitpoints, "the granite maul hurt a flying npc")
            assertEquals(energy, energy(state), "special energy spent on a refused attack")

            val halberd = state.cacheTypes.objs.values.first { it.internalName == HALBERD }
            assertEquals(WeaponCategory.Polearm, WeaponCategory.getOrUnarmed(halberd.weaponCategory), "$HALBERD: no polearm")
            player.worn[Wearpos.RightHand.slot] = InvObj(halberd)
            player.opNpc2(npc)
            advanceUntil({ npc.hitpoints < 200 }, timeoutTicks = HALBERD_TICKS) { "no halberd hit on a flying npc in $HALBERD_TICKS ticks" }
        }
    }

    @Test
    fun GameTestState.`quick smash on a flying npc is refused and not activated`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val npc = setUp(state, "granite_maul", npc = FLYING)
            val maul = state.cacheTypes.objs.values.first { it.internalName == "granite_maul" }
            val special = deps.specials[InvObj(maul)] as SpecialAttack.Instant
            // The attack op (set straight away, as the click would after its tick), then the bar: the maul's own
            // check, before PvNCombat's turn.
            player.interaction = InteractionNpcOp(InteractionOp.Op2, npc, hasOpTrigger = true, hasApTrigger = false)
            assertTrue(GraniteMaulSpecialAttack.attackTarget(player) === npc, "the attack op targets the flying npc")
            var activated = true
            player.withProtectedAccess { activated = with(special.special) { activate() } }
            assertFalse(activated, "Quick Smash activated on a flying npc (an activated one is paid for)")
            advance(ticks = 1)
            assertEquals(200, npc.hitpoints, "Quick Smash hurt a flying npc")
        }
    }

    private fun GameTestScope.setUp(state: GameTestState, weapon: String, defence: Int = 1, npc: String = "man"): Npc {
        for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        for (stat in listOf(stats.attack, stats.strength, stats.hitpoints, stats.defence, stats.prayer)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        player.worn[Wearpos.RightHand.slot] = InvObj(state.cacheTypes.objs.values.first { it.internalName == weapon })
        varp(state, "sa_energy", 1000)
        varp(state, "sa_attack", 1)
        advance(ticks = 10)
        val type = state.cacheTypes.npcs.values.first { it.internalName == npc }
        val spawned = spawnNpc(player.coords.translate(-type.size, 0), type)
        spawned.infoProtocol = ObservedNpcInfo
        spawned.baseDefenceLvl = defence
        spawned.defenceLvl = defence
        spawned.baseHitpointsLvl = 200
        spawned.hitpoints = 200
        return spawned
    }

    private fun GameTestScope.varp(state: GameTestState, name: String, value: Int) =
        VarPlayerIntMapSetter.set(player, state.cacheTypes.varps.values.first { it.internalName == name }, value)

    private fun GameTestScope.energy(state: GameTestState): Int =
        player.vars[state.cacheTypes.varps.values.first { it.internalName == "sa_energy" }]

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private object FightModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
            install(org.rsmod.api.specials.SpecialAttackModule())
            Multibinder.newSetBinder(binder(), SpecialAttackMap::class.java)
                .addBinding()
                .to(GraniteMaulSpecialAttack::class.java)
        }
    }

    private companion object {
        val SPOT = CoordGrid(6400, 6400)

        val MAULS = listOf("granite_maul", "granite_maul_plus", "granite_maul_pretty", "granite_maul_pretty_plus")
        const val FLYING = "godwars_armadyl_bodyguard_kilisa"
        const val FLYING_MESSAGE = "The Aviansie is flying too high for you to attack using melee."
        const val HALBERD = "dragon_halberd"
        const val REFUSAL_TICKS = 8
        const val HALBERD_TICKS = 30

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> = Class.forName(name).kotlin as KClass<out PluginScript>

        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(
                script("org.rsmod.api.combat.scripts.PvNCombatScript"),
                script("org.rsmod.api.combat.scripts.NpcRetaliateScript"),
                script("org.rsmod.api.specials.scripts.SpecialAttackScript"),
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
                NpcHitScript::class,
                PlayerHitScript::class,
                NpcDeathScript::class,
            )
    }
}
