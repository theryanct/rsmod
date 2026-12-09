package org.rsmod.content.generic.poison

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.events.NpcHitEvents
import org.rsmod.api.npc.isInCombat
import org.rsmod.api.npc.isOutOfCombat
import org.rsmod.api.player.poison.POISON_HIT_INTERVAL
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Weapon poison (OSRS Wiki "Weapon poison" (+)/(++), "Poison" Mechanics/Notes, Mod Ash 2017).
 * The numbers and gates are checked directly; one real fight checks the wiring: a poisoned dagger's
 * hit poisons, the poison hits 30 ticks later from no source (no poisoner XP), leaving combat cures.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WeaponPoisonTest {
    class Deps @Inject constructor()

    @AfterEach
    fun resetSeam() {
        WeaponPoison.forceRoll = false
    }

    @Test
    fun GameTestState.`a p++ dart poisons at 4 in a real ranged fight`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            WeaponPoison.forceRoll = true
            try {
                for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
                player.placeAt(SPOT)
                for (stat in listOf(stats.ranged, stats.hitpoints, stats.defence)) {
                    player.setBaseLevel(stat, 99)
                    player.setCurrentLevel(stat, 99)
                }
                // Thrown: the darts are the right hand (no secondary ammo obj).
                player.worn[Wearpos.RightHand.slot] =
                    InvObj(state.cacheTypes.objs.values.first { it.internalName == "bronze_dart_p++" }, count = 500)
                advance(ticks = 10)
                val type = state.cacheTypes.npcs.values.first { it.internalName == "man" }
                val npc = spawnNpc(player.coords.translate(-type.size - 2, 0), type)
                npc.infoProtocol = ObservedNpcInfo
                npc.baseHitpointsLvl = 500
                npc.hitpoints = 500
                val impacts = ArrayList<Pair<HitType, Int>>()
                eventBus.subscribeUnbound(NpcHitEvents.AnyImpact::class.java) {
                    if (this.npc === npc) impacts += hit.type to hit.damage
                }
                player.opNpc2(npc)
                advanceUntil({ WeaponPoison.severityOf(npc) != null }, timeoutTicks = 40) {
                    "never poisoned; impacts seen: $impacts"
                }
                assertTrue(impacts.any { it.first == HitType.Ranged && it.second > 0 }, "a damaging ranged impact: $impacts")
                assertEquals(16, WeaponPoison.severityOf(npc), "p++ ranged = melee 30 - 14")
                WeaponPoison.forceRoll = false
                advanceUntil({ impacts.any { it.first == HitType.Typeless } }, timeoutTicks = POISON_HIT_INTERVAL + 2) {
                    "no poison hit within a period; impacts: $impacts"
                }
                assertEquals(4, impacts.first { it.first == HitType.Typeless }.second, "p++ ranged starts at 4")
            } finally {
                WeaponPoison.forceRoll = false
            }
        }
    }

    @Test
    fun `starting damage and totals match the wiki for every tier`() {
        // tier -> (melee start, melee total, ranged start, ranged total)
        val wiki = mapOf(1 to listOf(4, 50, 2, 7), 2 to listOf(5, 75, 3, 18), 3 to listOf(6, 105, 4, 34))
        for ((tier, w) in wiki) {
            val melee = WeaponPoison.hits(WeaponPoison.startSeverity(tier, melee = true))
            val ranged = WeaponPoison.hits(WeaponPoison.startSeverity(tier, melee = false))
            assertEquals(w[0], melee.first(), "tier $tier melee start")
            assertEquals(w[1], melee.sum(), "tier $tier melee total")
            assertEquals(w[2], ranged.first(), "tier $tier ranged start")
            assertEquals(w[3], ranged.sum(), "tier $tier ranged total")
            // Ranged is the same rule 14 severity lower.
            assertEquals(WeaponPoison.startSeverity(tier, true) - 14, WeaponPoison.startSeverity(tier, false))
        }
        // p++ melee: 6 x5, 5 x5 .. 1 x5 = 105 over 30 hits (900 ticks).
        val ppp = WeaponPoison.hits(WeaponPoison.startSeverity(3, melee = true))
        assertEquals((6 downTo 1).flatMap { d -> List(5) { d } }, ppp)
        assertEquals(900, ppp.size * POISON_HIT_INTERVAL)
    }

    @Test
    fun `only a damaging player hit on a poisonable npc can poison`() {
        assertTrue(WeaponPoison.canPoison(fromPlayer = true, damage = 1, immune = false))
        assertFalse(WeaponPoison.canPoison(fromPlayer = true, damage = 0, immune = false), "a 0 never poisons")
        assertFalse(WeaponPoison.canPoison(fromPlayer = true, damage = 5, immune = true), "immune")
        assertFalse(WeaponPoison.canPoison(fromPlayer = false, damage = 5, immune = false), "not a player's hit")
    }

    @Test
    fun `a same tier roll resets the duration, a weaker one keeps the stronger`() {
        val p = WeaponPoison.startSeverity(1, melee = true)
        val ppp = WeaponPoison.startSeverity(3, melee = true)
        assertTrue(WeaponPoison.replaces(null, p), "unpoisoned")
        assertTrue(WeaponPoison.replaces(p - 7, p), "same tier part-way through: reset")
        assertTrue(WeaponPoison.replaces(p, ppp), "upgrade")
        assertFalse(WeaponPoison.replaces(ppp, p), "downgrade keeps the stronger (authored)")
    }

    @Test
    fun GameTestState.`an immune npc type carries the cache param`() = runBasicGameTest {
        val chicken = cacheTypes.npcs.values.first { it.internalName == "chicken" }
        assertEquals(1, chicken.paramOrNull(params.poison_immunity), "chicken poison_immunity")
    }

    @Test
    fun GameTestState.`a poisoned dagger poisons in a real fight, ticks sourceless, and leaving combat cures`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            WeaponPoison.forceRoll = true
            try {
                for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
                player.placeAt(SPOT)
                for (stat in listOf(stats.attack, stats.strength, stats.hitpoints, stats.defence)) {
                    player.setBaseLevel(stat, 99)
                    player.setCurrentLevel(stat, 99)
                }
                player.worn[Wearpos.RightHand.slot] =
                    InvObj(state.cacheTypes.objs.values.first { it.internalName == "bronze_dagger_p" })
                advance(ticks = 10)
                val type = state.cacheTypes.npcs.values.first { it.internalName == "man" }
                val npc = spawnNpc(player.coords.translate(-type.size, 0), type)
                npc.infoProtocol = ObservedNpcInfo
                // Base too: hitpoints above base decay back toward it.
                npc.baseHitpointsLvl = 500
                npc.hitpoints = 500
                val impacts = ArrayList<Pair<HitType, Int>>()
                val sourced = ArrayList<Boolean>()
                eventBus.subscribeUnbound(NpcHitEvents.AnyImpact::class.java) {
                    if (this.npc === npc) {
                        impacts += hit.type to hit.damage
                        sourced += hit.isFromPlayer
                    }
                }

                player.opNpc2(npc)
                advanceUntil({ WeaponPoison.severityOf(npc) != null }, timeoutTicks = 40) {
                    "never poisoned; impacts seen: $impacts"
                }
                assertTrue(impacts.any { it.first == HitType.Melee && it.second > 0 }, "a damaging melee impact: $impacts")
                assertEquals(WeaponPoison.startSeverity(1, melee = true), WeaponPoison.severityOf(npc))
                WeaponPoison.forceRoll = false

                // The first poison hit lands one period after the poisoning hit: a Typeless 4 from no one.
                advanceUntil({ impacts.any { it.first == HitType.Typeless } }, timeoutTicks = POISON_HIT_INTERVAL + 2) {
                    "no poison hit within a period; impacts: $impacts"
                }
                val i = impacts.indexOfFirst { it.first == HitType.Typeless }
                assertEquals(4, impacts[i].second, "weapon poison (p) melee hits 4")
                assertFalse(sourced[i], "the poison hit has no source (no poisoner XP)")

                // Leave (far past its chase range): once the npc is out of combat its next poison
                // tick cures it.
                allocZoneCollision(FAR)
                player.placeAt(FAR)
                advanceUntil({ npc.isOutOfCombat() }, timeoutTicks = 60) { "the npc stayed in combat" }
                // Npcs with no player nearby don't process timers: come back (not attacking) and the
                // next poison tick finds it out of combat and cures it.
                player.placeAt(SPOT.translate(6, 0))
                val before = WeaponPoison.severityOf(npc)
                advance(ticks = POISON_HIT_INTERVAL + 1)
                assertNull(WeaponPoison.severityOf(npc), "out of combat: cured (was $before, in combat ${npc.isInCombat()})")
            } finally {
                WeaponPoison.forceRoll = false
            }
        }
    }

    @Test
    fun GameTestState.`the wiki's poison-immune forms are immune, other forms of the same npc are not`() = runBasicGameTest {
        val names = cacheTypes.npcs.values.mapTo(HashSet()) { it.internalName }
        for (name in listOf("godwars_bandos_avatar", "swamp_wallbeast", "swamp_wallbeast_combat", "abyssalsire_sire_puppet")) {
            assertTrue(name in names, "$name is a cache npc")
            assertTrue(PoisonImmunity.isImmune(name), "$name immune")
        }
        // Sigmund's DttD forms aren't immune (the Wiki lists only his other quests' forms).
        assertTrue("dttd_sigmund_melee" in names)
        assertFalse(PoisonImmunity.isImmune("dttd_sigmund_melee"), "dttd Sigmund poisonable")
        assertFalse(PoisonImmunity.isImmune("man"))
        assertEquals(1135, PoisonImmunity.size, "one row per immune npc id")
    }

    @Test
    fun GameTestState.`a poisoned dagger never poisons general graardor`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            WeaponPoison.forceRoll = true
            try {
                for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
                player.placeAt(SPOT)
                for (stat in listOf(stats.attack, stats.strength, stats.hitpoints, stats.defence)) {
                    player.setBaseLevel(stat, 99)
                    player.setCurrentLevel(stat, 99)
                }
                player.worn[Wearpos.RightHand.slot] =
                    InvObj(state.cacheTypes.objs.values.first { it.internalName == "bronze_dagger_p++" })
                // Graardor hits back hard: enough hitpoints to outlast a few of his hits.
                player.setCurrentLevel(stats.hitpoints, 255)
                advance(ticks = 10)
                val type = state.cacheTypes.npcs.values.first { it.internalName == "godwars_bandos_avatar" }
                val npc = spawnNpc(player.coords.translate(-type.size, 0), type)
                npc.infoProtocol = ObservedNpcInfo
                npc.baseHitpointsLvl = 5000
                npc.hitpoints = 5000
                npc.defenceLvl = 1
                npc.baseDefenceLvl = 1
                val damaging = ArrayList<Int>()
                eventBus.subscribeUnbound(NpcHitEvents.AnyImpact::class.java) {
                    if (this.npc === npc && hit.type == HitType.Melee && hit.damage > 0) damaging += hit.damage
                }
                player.opNpc2(npc)
                advanceUntil({ damaging.size >= 2 }, timeoutTicks = 60) { "never landed two damaging hits" }
                assertNull(WeaponPoison.severityOf(npc), "Graardor poisoned despite the Wiki's immunity")
            } finally {
                WeaponPoison.forceRoll = false
            }
        }
    }

    @Test
    fun GameTestState.`an unpoisoned dagger never poisons`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            WeaponPoison.forceRoll = true
            try {
                for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
                player.placeAt(SPOT)
                for (stat in listOf(stats.attack, stats.strength, stats.hitpoints, stats.defence)) {
                    player.setBaseLevel(stat, 99)
                    player.setCurrentLevel(stat, 99)
                }
                player.worn[Wearpos.RightHand.slot] =
                    InvObj(state.cacheTypes.objs.values.first { it.internalName == "bronze_dagger" })
                advance(ticks = 10)
                val type = state.cacheTypes.npcs.values.first { it.internalName == "man" }
                val npc = spawnNpc(player.coords.translate(-type.size, 0), type)
                npc.infoProtocol = ObservedNpcInfo
                npc.baseHitpointsLvl = 500
                npc.hitpoints = 500
                player.opNpc2(npc)
                advanceUntil({ npc.hitpoints < 500 }, timeoutTicks = 40) { "the dagger never hit" }
                advance(ticks = 8)
                assertNull(WeaponPoison.severityOf(npc), "an unpoisoned dagger poisoned the npc")
            } finally {
                WeaponPoison.forceRoll = false
            }
        }
    }

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private object FightModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
        }
    }

    private companion object {
        val SPOT = CoordGrid(6400, 6400)
        val FAR = CoordGrid(6464, 6464)

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> = Class.forName(name).kotlin as KClass<out PluginScript>

        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(
                script("org.rsmod.api.combat.scripts.PvNCombatScript"),
                script("org.rsmod.api.combat.scripts.NvPCombatScript"),
                script("org.rsmod.api.combat.scripts.NpcRetaliateScript"),
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
                NpcHitScript::class,
                PlayerHitScript::class,
                NpcDeathScript::class,
                WeaponPoison::class,
            )
    }
}
