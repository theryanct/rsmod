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
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.other.special.attacks.melee.MoreMeleeSpecialAttacks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * MoreMeleeSpecialAttacks in a real fight: each weapon's special fires and spends its cache energy,
 * Hammer Blow always deals at least 5, and Favour of the War God restores the wielder's Prayer by
 * the damage. The Wiki formulas are pinned without a fight.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MoreMeleeSpecialTest {
    class Deps @Inject constructor()

    @Test
    fun `hammer blow adds 5 even on a miss`() {
        assertEquals(5, MoreMeleeSpecialAttacks.hammerBlow(null))
        assertEquals(5, MoreMeleeSpecialAttacks.hammerBlow(0))
        assertEquals(30, MoreMeleeSpecialAttacks.hammerBlow(25))
    }

    @Test
    fun `weaken drains a percent of the base level plus one`() {
        // Arclight 5% + 1 (10% + 1 vs demons); Emberlight vs demons 15% + 1.
        assertEquals(5, MoreMeleeSpecialAttacks.weakenDrain(99, 5))
        assertEquals(10, MoreMeleeSpecialAttacks.weakenDrain(99, 10))
        assertEquals(15, MoreMeleeSpecialAttacks.weakenDrain(99, 15))
        assertEquals(1, MoreMeleeSpecialAttacks.weakenDrain(1, 5))
    }

    @Test
    fun GameTestState.`every special fires and spends its cache energy`() {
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
    fun GameTestState.`hammer blow always deals at least 5`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val npc = setUp(state, "granite_hammer", defence = 1)
            npc.baseDefenceLvl = 99
            npc.defenceLvl = 99
            val hp = npc.hitpoints
            player.opNpc2(npc)
            advanceUntil({ energy(state) < 1000 }, timeoutTicks = 10) { "no Hammer Blow" }
            advanceUntil({ npc.hitpoints < hp }, timeoutTicks = 5) { "Hammer Blow dealt nothing" }
            assertTrue(hp - npc.hitpoints >= 5, "at least 5: ${hp - npc.hitpoints}")
        }
    }

    @Test
    fun GameTestState.`favour of the war god restores prayer by the damage`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val npc = setUp(state, "ancient_goblin_mace", defence = 1)
            var restored = false
            for (attempt in 1..10) {
                player.setCurrentLevel(stats.prayer, 10)
                varp(state, "sa_energy", 1000)
                varp(state, "sa_attack", 1)
                val hp = npc.hitpoints
                player.opNpc2(npc)
                advanceUntil({ energy(state) < 1000 }, timeoutTicks = 10) { "no special (attempt $attempt)" }
                if (player.stat(stats.prayer) > 10) {
                    advanceUntil({ npc.hitpoints < hp }, timeoutTicks = 5) { "prayer restored without a hit" }
                    assertEquals(10 + (hp - npc.hitpoints), player.stat(stats.prayer), "prayer + damage")
                    restored = true
                    break
                }
                advance(ticks = 3)
            }
            assertTrue(restored, "no landing special in 10 tries")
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
                .to(MoreMeleeSpecialAttacks::class.java)
        }
    }

    private companion object {
        val SPOT = CoordGrid(6400, 6400)

        /** Every obj MoreMeleeSpecialAttacks registers. */
        val WEAPONS =
            listOf(
                "saradomin_sword",
                "granite_hammer",
                "arclight",
                "emberlight",
                "ancient_goblin_mace",
                "rune_claws",
                "brain_anchor",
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
