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
import org.rsmod.api.combat.manager.PlayerAccuracyOverrides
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
import org.rsmod.content.other.special.attacks.ranged.StandardRangedSpecialAttacks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The standard ranged specials (StandardRangedSpecialAttacks) in a real fight: the attack op with
 * the special bar on spends each weapon's cache energy and the special's ammo (two arrows for
 * Snapshot, two knives for Duality, one otherwise) with no extra attack a tick later, Soulshot lowers
 * Magic by its damage, the comp bow's Powershot takes the longbow's speed, and a last knife is
 * thrown alone. The Wiki's bow-spec max hit is pinned without a fight.
 */
@Execution(ExecutionMode.SAME_THREAD)
class StandardRangedSpecialTest {
    class Deps @Inject constructor()

    @Test
    fun `bow specials use the wiki max hit formula`() {
        // floor(0.5 + (99 + 10) x (49 + 64) / 640) = floor(19.745) = 19 (rune arrows, str 49).
        assertEquals(19, StandardRangedSpecialAttacks.bowSpecMaxHit(99, 49))
        // floor(0.5 + 11 x 64 / 640) = floor(1.6) = 1.
        assertEquals(1, StandardRangedSpecialAttacks.bowSpecMaxHit(1, 0))
    }

    /**
     * The bow-spec max is cut as every ranged max is (PlayerAccuracyOverrides.cutMaxHit, a boss's own rule: the Eclipse
     * Moon's glance): a cut of 12 takes 12 off it for the npc the rule names only, a cut of 0 is the same max as no rule.
     */
    @Test
    fun GameTestState.`a max-hit cut lowers the bow-spec max for its npc only, and a cut of 0 leaves it`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val type = state.cacheTypes.npcs.values.first { it.internalName == CUT_NPC }
            val cut = Npc(type, player.coords.translate(2, 0))
            val other = Npc(type, player.coords.translate(-2, 0))
            fun max(npc: Npc) = StandardRangedSpecialAttacks.bowSpecMax(player, npc, 99, 49)
            try {
                PlayerAccuracyOverrides.registerMaxHitCut(CUT_RULE) { _, npc, style -> if (npc === cut && style == "ranged") 12 else 0 }
                assertEquals(19 - 12, max(cut), "the cut npc")
                assertEquals(19, max(other), "another npc")
                PlayerAccuracyOverrides.registerMaxHitCut(CUT_RULE) { _, _, _ -> 0 }
                assertEquals(19, max(cut), "a cut of 0")
            } finally {
                PlayerAccuracyOverrides.remove(CUT_RULE)
            }
            assertEquals(19, max(cut), "no rule")
        }
    }

    @Test
    fun GameTestState.`every standard ranged special fires, spends its cache energy and its ammo`() {
        val state = this
        val energyEnum = cacheTypes.enums.values.first { it.internalName == "sa_energy_requirements" }
        for (weapon in WEAPONS) {
            runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
                val obj = state.cacheTypes.objs.values.first { it.internalName == weapon.obj }
                val cost = checkNotNull(energyEnum.primitiveMap[obj.id] as? Int) { "${weapon.obj} has no energy" }
                val npc = setUp(state, weapon)
                val before = ammoCount(weapon)
                player.opNpc2(npc)
                advanceUntil({ energy(state) < 1000 }, timeoutTicks = 10) { "${weapon.obj}: no special fired" }
                assertEquals(1000 - cost, energy(state), "${weapon.obj}: energy spent")
                assertEquals(before - weapon.used, ammoCount(weapon), "${weapon.obj}: ammo spent")
                // A tick later still nothing more: the special is followed by the weapon's delay,
                // not an extra attack (every weapon here waits at least 3 ticks).
                advance(ticks = 1)
                assertEquals(before - weapon.used, ammoCount(weapon), "${weapon.obj}: no extra attack")
            }
        }
    }

    @Test
    fun GameTestState.`magic comp bow powershot takes the magic longbow's speed`() {
        val state = this
        // Wiki: the comp bow's special uses the magic longbow's attack speed (a tick slower).
        val delays =
            listOf("magic_longbow", "trail_composite_bow_magic").map { name ->
                var delay = 0
                runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
                    val npc = setUp(state, WEAPONS.first { it.obj == name })
                    player.opNpc2(npc)
                    advanceUntil({ energy(state) < 1000 }, timeoutTicks = 10) { "$name: no Powershot" }
                    delay = player.actionDelay - player.currentMapClock
                }
                delay
            }
        assertTrue(delays[0] > 0, "the longbow's delay was read: $delays")
        assertEquals(delays[0], delays[1], "comp bow Powershot delay = magic longbow's")
    }

    @Test
    fun GameTestState.`duality with one knife left throws it and stops`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val weapon = WEAPONS.first { it.obj == "dragon_knife" }
            val npc = setUp(state, weapon, count = 1)
            player.opNpc2(npc)
            advanceUntil({ energy(state) < 1000 }, timeoutTicks = 10) { "no Duality" }
            assertEquals(0, ammoCount(weapon), "the one knife was thrown")
        }
    }

    @Test
    fun GameTestState.`soulshot lowers magic by its damage, only while magic is not lowered`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val weapon = WEAPONS.first { it.obj == "daganoth_cave_magic_shortbow" }
            val npc = setUp(state, weapon)
            npc.baseMagicLvl = 90
            npc.magicLvl = 90
            // Soulshot always hits; its 1..max roll is never 0 with 99 Ranged and rune arrows.
            val hp = npc.hitpoints
            player.opNpc2(npc)
            advanceUntil({ energy(state) < 1000 }, timeoutTicks = 10) { "no Soulshot" }
            advanceUntil({ npc.hitpoints < hp }, timeoutTicks = 10) { "Soulshot dealt no damage" }
            val damage = hp - npc.hitpoints
            // Bow-spec max hit with 99 Ranged and rune arrows (str 49) is 19.
            assertTrue(damage in 1..19, "Soulshot damage $damage within 1..19")
            assertEquals(90 - damage, npc.magicLvl, "Magic down by the damage")

            // Magic is lowered now: a second Soulshot leaves it alone.
            val lowered = npc.magicLvl
            varp(state, "sa_energy", 1000)
            varp(state, "sa_attack", 1)
            val hp2 = npc.hitpoints
            player.opNpc2(npc)
            advanceUntil({ energy(state) < 1000 }, timeoutTicks = 10) { "no second Soulshot" }
            advanceUntil({ npc.hitpoints < hp2 }, timeoutTicks = 10) { "second Soulshot dealt no damage" }
            assertEquals(lowered, npc.magicLvl, "no drain while Magic is lowered")
            assertTrue(lowered < 90)
        }
    }

    private fun GameTestScope.ammoCount(weapon: Weapon): Int =
        if (weapon.ammo == null) {
            player.worn[Wearpos.RightHand.slot]?.count ?: 0
        } else {
            player.worn[Wearpos.Quiver.slot]?.count ?: 0
        }

    private fun GameTestScope.setUp(state: GameTestState, weapon: Weapon, count: Int = 100): Npc {
        for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        for (stat in listOf(stats.ranged, stats.hitpoints, stats.defence, stats.prayer)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        fun obj(name: String) = state.cacheTypes.objs.values.first { it.internalName == name }
        if (weapon.ammo == null) {
            player.worn[Wearpos.RightHand.slot] = InvObj(obj(weapon.obj), count = count)
        } else {
            player.worn[Wearpos.RightHand.slot] = InvObj(obj(weapon.obj))
            player.worn[Wearpos.Quiver.slot] = InvObj(obj(weapon.ammo), count = count)
        }
        varp(state, "sa_energy", 1000)
        varp(state, "sa_attack", 1)
        advance(ticks = 10)
        val type = state.cacheTypes.npcs.values.first { it.internalName == "man" }
        val npc = spawnNpc(player.coords.translate(-type.size - 2, 0), type)
        npc.infoProtocol = ObservedNpcInfo
        npc.baseDefenceLvl = 1
        npc.defenceLvl = 1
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
                .to(StandardRangedSpecialAttacks::class.java)
        }
    }

    /** A weapon, its quiver ammo (null: the weapon is thrown) and the ammo one special spends. */
    data class Weapon(val obj: String, val ammo: String?, val used: Int)

    private companion object {
        val SPOT = CoordGrid(6400, 6400)
        const val CUT_NPC = "man"
        const val CUT_RULE = "StandardRangedSpecialTest.cut"

        /** Every obj StandardRangedSpecialAttacks registers. */
        val WEAPONS =
            listOf(
                Weapon("magic_shortbow", "rune_arrow", 2),
                Weapon("magic_shortbow_i", "rune_arrow", 2),
                Weapon("magic_longbow", "rune_arrow", 1),
                Weapon("trail_composite_bow_magic", "rune_arrow", 1),
                Weapon("daganoth_cave_magic_shortbow", "rune_arrow", 1),
                Weapon("light_ballista", "rune_javelin", 1),
                Weapon("heavy_ballista", "rune_javelin", 1),
                Weapon("heavy_ballista_ornament", "rune_javelin", 1),
                Weapon("dragon_knife", null, 2),
                Weapon("dragon_knife_p", null, 2),
                Weapon("dragon_knife_p+", null, 2),
                Weapon("dragon_knife_p++", null, 2),
                Weapon("dragon_thrownaxe", null, 1),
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
