package org.rsmod.content.generic.poison

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.BoltEffectRules
import org.rsmod.api.combat.BoltEffects
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.manager.PlayerAccuracyOverrides
import org.rsmod.api.combat.scripts.BoltEffectsScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.events.NpcHitEvents
import org.rsmod.api.player.poison.POISON_HIT_INTERVAL
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * rsmod-backlog#1453: an enchanted emerald bolt's Magical Poison on npcs (Wiki "Emerald bolts (e)": "5 poison damage",
 * "75 health points over 7.5 minutes"); only on a hit that deals damage. BoltEffects publishes the poison when the hit lands and this module's weapon
 * poison script applies it: if nobody listens, the first case fails. The real fight shows it with the game's own
 * processing: the player's attacks, the npc's queues and the hit's landing, nothing called by hand. A poison-immune npc (the Corporeal Beast,
 * poison_immune_npcs.tsv) gets nothing.
 */
@Execution(ExecutionMode.SAME_THREAD)
class EmeraldBoltPoisonTest {
    class Deps @Inject constructor(val bolts: BoltEffects)

    @AfterEach
    fun clearOverrides() {
        PlayerAccuracyOverrides.clear()
    }

    @Test
    fun GameTestState.`an emerald proc poisons the npc at 5 when the hit lands`() =
        runInjectedGameTest(Deps::class, EmeraldModule, *SCRIPTS) { deps ->
            val npc = setUp("man")
            random.next = 0 // under 550 in 1000: the effect
            assertTrue(land(deps, npc, shoot(deps, npc)) > 0, "the hit landed and dealt damage")
            assertEquals(BoltEffectRules.EMERALD_POISON * 5, WeaponPoison.severityOf(npc), "poisoned at 5 (severity 25)")
        }

    @Test
    fun GameTestState.`a real fight with emerald bolts poisons the npc at 5`() =
        runInjectedGameTest(Deps::class, FightModule, *FIGHT_SCRIPTS) { _ ->
            allocZoneCollision(SPOT)
            player.placeAt(SPOT.translate(-4, 0))
            for (stat in listOf(stats.hitpoints, stats.ranged, stats.defence)) {
                player.setBaseLevel(stat, 99)
                player.setCurrentLevel(stat, 99)
            }
            player.worn[Wearpos.RightHand.slot] = InvObj(obj("xbows_crossbow_runite"))
            player.worn[Wearpos.Quiver.slot] = InvObj(obj(EMERALD), count = 500)
            // As WeaponPoisonTest: an attack at clock 1 is refused (isInPvpCombat, 0 + 8 >= clock).
            advance(ticks = 10)
            val npc = spawnNpc(SPOT, npcTypes.values.first { it.internalName == "man" })
            npc.infoProtocol = ObservedNpcInfo
            npc.baseHitpointsLvl = 1000
            npc.hitpoints = 1000
            // Every shot hits; each hit has the 55% roll (no pinned random).
            PlayerAccuracyOverrides.registerSureHit(OWNER) { _, _ -> true }
            var damaging = 0
            eventBus.subscribeUnbound(NpcHitEvents.AnyImpact::class.java) { if (hit.damage > 0) damaging++ }
            player.opNpc2(npc)
            advanceUntil({ WeaponPoison.severityOf(npc) != null }, timeoutTicks = 100) {
                "never poisoned in 100 ticks ($damaging damaging hits landed)"
            }
            check(damaging > 0) { "poisoned with no hit landed" }
            // Weapon poison can't start at 25 on a ranged hit (its ranged starts are 16 at most): this is the emerald's.
            assertEquals(BoltEffectRules.EMERALD_POISON * 5, WeaponPoison.severityOf(npc))
        }

    @Test
    fun GameTestState.`no proc, no poison`() =
        runInjectedGameTest(Deps::class, EmeraldModule, *SCRIPTS) { deps ->
            val npc = setUp("man")
            random.next = 999 // over 550 in 1000
            assertTrue(land(deps, npc, shoot(deps, npc)) > 0, "the hit landed and dealt damage")
            assertNull(WeaponPoison.severityOf(npc))
        }

    @Test
    fun GameTestState.`an emerald proc on a hit that deals nothing doesn't poison`() =
        runInjectedGameTest(Deps::class, EmeraldModule, *SCRIPTS) { deps ->
            val npc = setUp("man")
            random.next = 0
            shoot(deps, npc)
            assertEquals(0, land(deps, npc, damage = 0), "the hit landed, dealing 0") // as a shield or an immunity cut it
            assertNull(WeaponPoison.severityOf(npc), "poisoned by a hit that dealt 0")
        }

    @Test
    fun GameTestState.`a poison-immune npc isn't poisoned by an emerald proc`() =
        runInjectedGameTest(Deps::class, EmeraldModule, *SCRIPTS) { deps ->
            val corp = setUp("corp_beast")
            // The max hit: the Corporeal Beast's cut can't take a low roll to 0, so the hit surely deals damage.
            PlayerAccuracyOverrides.registerMaxHit(OWNER) { _, _, _, _ -> true }
            random.next = 0
            assertTrue(land(deps, corp, shoot(deps, corp)) > 0, "the hit landed and dealt damage")
            assertNull(WeaponPoison.severityOf(corp))
        }

    @Test
    fun `the poison at 5 deals 75 over 25 hits, 7 and a half minutes`() {
        val hits = WeaponPoison.hits(BoltEffectRules.EMERALD_POISON * 5)
        assertEquals((5 downTo 1).flatMap { d -> List(5) { d } }, hits)
        assertEquals(75, hits.sum())
        assertEquals(450, hits.size * POISON_HIT_INTERVAL * 6 / 10, "seconds: 7.5 minutes")
    }

    private fun GameTestScope.setUp(npcName: String): Npc {
        allocZoneCollision(SPOT)
        player.placeAt(SPOT.translate(-4, 0))
        for (stat in listOf(stats.hitpoints, stats.ranged)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        advance(ticks = 1)
        val npc = spawnNpc(SPOT, npcTypes.values.first { it.internalName == npcName })
        // The base too: the headbar is drawn from hitpoints over the base, and a fill over 255 throws before the
        // hit's events go out.
        npc.baseHitpointsLvl = 1000
        npc.hitpoints = 1000
        // A sure hit: the emerald rolls only on a successful one.
        PlayerAccuracyOverrides.registerSureHit(OWNER) { _, _ -> true }
        return npc
    }

    private fun GameTestScope.shoot(deps: Deps, npc: Npc): Int {
        val attack = CombatAttack.Ranged(InvObj(obj("xbows_crossbow_runite")), type = null, style = null)
        return deps.bolts.rollDamage(player, npc, attack, obj(EMERALD), clientDelay = 0, serverDelay = 1)
    }

    /** Queues the shot and lets it land: the damage its landing dealt (it fails if no hit landed). */
    private fun GameTestScope.land(deps: Deps, npc: Npc, damage: Int): Int {
        val shot = deps.bolts.queueShot(player, npc, obj(EMERALD), damage, clientDelay = 0, serverDelay = 1)
        var dealt = -1
        eventBus.subscribeUnbound(NpcHitEvents.AnyImpact::class.java) { if (hit === shot) dealt = hit.damage }
        advance(ticks = 3)
        check(dealt >= 0) { "the shot's hit never landed" }
        return dealt
    }

    private fun GameTestScope.obj(name: String): UnpackedObjType = objTypes.values.first { it.internalName == name }

    private object EmeraldModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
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
        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> = Class.forName(name).kotlin as KClass<out PluginScript>

        /** WeaponPoisonTest's real fight, with the bolt effects. */
        val FIGHT_SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(
                script("org.rsmod.api.combat.scripts.PvNCombatScript"),
                script("org.rsmod.api.combat.scripts.NvPCombatScript"),
                script("org.rsmod.api.combat.scripts.NpcRetaliateScript"),
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
                NpcHitScript::class,
                PlayerHitScript::class,
                NpcDeathScript::class,
                BoltEffectsScript::class,
                WeaponPoison::class,
            )
        val SPOT = CoordGrid(0, 50, 50, 20, 20)
        const val OWNER = "EmeraldBoltPoisonTest"
        const val EMERALD = "xbows_crossbow_bolts_mithril_tipped_emerald_enchanted"
        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
                NpcHitScript::class,
                BoltEffectsScript::class,
                WeaponPoison::class,
            )
    }
}
