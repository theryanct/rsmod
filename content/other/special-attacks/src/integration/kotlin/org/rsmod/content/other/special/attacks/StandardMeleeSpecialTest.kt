package org.rsmod.content.other.special.attacks

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import com.google.inject.multibindings.Multibinder
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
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
import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.other.special.attacks.melee.StandardMeleeSpecialAttacks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The standard melee specials (StandardMeleeSpecialAttacks) in a real fight: the attack op with the
 * special bar on spends each weapon's cache energy (the spec ran, not a plain attack), and Smash
 * drains Defence by 30% when it deals damage. The Wiki formulas are pinned without a fight.
 */
@Execution(ExecutionMode.SAME_THREAD)
class StandardMeleeSpecialTest {
    class Deps @Inject constructor()

    @Test
    fun `smash drains 30 percent of current defence, rounded down`() {
        // Wiki: 75 loses 22 (to 53), then 53 loses 15 (to 38).
        assertEquals(22, StandardMeleeSpecialAttacks.smashDrain(75))
        assertEquals(15, StandardMeleeSpecialAttacks.smashDrain(53))
        assertEquals(0, StandardMeleeSpecialAttacks.smashDrain(3))
    }

    @Test
    fun `energy drain moves a tenth of the target's run energy, capped at the maximum`() {
        assertEquals(9000 to 2000, StandardMeleeSpecialAttacks.drainRunEnergy(10000, 1000))
        assertEquals(9 to 10000, StandardMeleeSpecialAttacks.drainRunEnergy(9, 10000))
        assertEquals(4500 to 10000, StandardMeleeSpecialAttacks.drainRunEnergy(5000, 9900))
    }

    @Test
    fun `penance adds half a percent per missing prayer point`() {
        assertEquals(1.0, StandardMeleeSpecialAttacks.penanceMultiplier(0))
        assertEquals(1.495, StandardMeleeSpecialAttacks.penanceMultiplier(99), 1e-9)
    }

    @Test
    fun GameTestState.`every standard melee special fires and spends its cache energy`() {
        val state = this
        val energyEnum = cacheTypes.enums.values.first { it.internalName == "sa_energy_requirements" }
        for (weapon in WEAPONS) {
            runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
                val obj = state.cacheTypes.objs.values.first { it.internalName == weapon }
                val cost = checkNotNull(energyEnum.primitiveMap[obj.id] as? Int) { "$weapon has no special energy" }
                val npc = setUp(state, weapon)
                player.opNpc2(npc)
                advanceUntil({ energy(state) < 1000 }, timeoutTicks = 10) { "$weapon: no special fired" }
                assertEquals(1000 - cost, energy(state), "$weapon: energy spent")
            }
        }
    }

    @Test
    fun GameTestState.`smash drains the target's defence when it hits`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val npc = setUp(state, "dragon_warhammer", defence = 1)
            // Specs until one lands (a miss deals 0): each refills the bar, and a Smash that dealt
            // nothing must leave Defence alone.
            var drained = false
            for (attempt in 1..10) {
                npc.baseDefenceLvl = 75
                npc.defenceLvl = 75
                varp(state, "sa_energy", 1000)
                varp(state, "sa_attack", 1)
                val hp = npc.hitpoints
                player.opNpc2(npc)
                advanceUntil({ energy(state) < 1000 }, timeoutTicks = 10) { "no Smash (attempt $attempt)" }
                advance(ticks = 3)
                if (npc.hitpoints < hp) {
                    assertEquals(53, npc.defenceLvl, "75 - 30% after a damaging Smash")
                    drained = true
                    break
                }
                assertEquals(75, npc.defenceLvl, "no drain without damage")
            }
            assertTrue(drained, "no damaging Smash in 10 specs")
        }
    }

    private fun GameTestScope.setUp(state: GameTestState, weapon: String, defence: Int = 1): Npc {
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
        val type = state.cacheTypes.npcs.values.first { it.internalName == "man" }
        val npc = spawnNpc(player.coords.translate(-type.size, 0), type)
        npc.infoProtocol = ObservedNpcInfo
        npc.baseDefenceLvl = defence
        npc.defenceLvl = defence
        npc.baseHitpointsLvl = 200
        npc.hitpoints = 200
        return npc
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
                .to(StandardMeleeSpecialAttacks::class.java)
        }
    }

    private companion object {
        val SPOT = CoordGrid(6400, 6400)

        /** Every obj StandardMeleeSpecialAttacks registers. */
        val WEAPONS =
            listOf(
                "dragon_dagger",
                "dragon_dagger_p",
                "dragon_dagger_p+",
                "dragon_dagger_p++",
                "dragon_mace",
                "dragon_shortsword",
                "dragon_warhammer",
                "dragon_warhammer_ornament",
                "dragon_scimitar",
                "dragon_scimitar_ornament",
                "abyssal_whip",
                "abyssal_whip_ice",
                "abyssal_whip_lava",
                "league_3_whip",
                "abyssal_dagger",
                "abyssal_dagger_p",
                "abyssal_dagger_p+",
                "abyssal_dagger_p++",
                "abyssal_bludgeon",
            )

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
