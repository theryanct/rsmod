package org.rsmod.content.generic.poison

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.BoltEffectRules
import org.rsmod.api.combat.BoltEffects
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.manager.PlayerAccuracyOverrides
import org.rsmod.api.combat.manager.PlayerAttackManager
import org.rsmod.api.combat.scripts.BoltEffectsScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.player.poison.POISON_HIT_INTERVAL
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * rsmod-backlog#1453: an enchanted emerald bolt's Magical Poison on npcs (Wiki "Emerald bolts (e)": "5 poison damage",
 * "75 health points over 7.5 minutes"). BoltEffects publishes the poison when the hit lands and this module's weapon
 * poison script applies it: if nobody listens, the first case fails. A poison-immune npc (the Corporeal Beast,
 * poison_immune_npcs.tsv) gets nothing.
 */
@Execution(ExecutionMode.SAME_THREAD)
class EmeraldBoltPoisonTest {
    class Deps @Inject constructor(val bolts: BoltEffects, val attacks: PlayerAttackManager)

    @AfterEach
    fun clearOverrides() {
        PlayerAccuracyOverrides.clear()
    }

    @Test
    fun GameTestState.`an emerald proc poisons the npc at 5 when the hit lands`() =
        runInjectedGameTest(Deps::class, EmeraldModule, *SCRIPTS) { deps ->
            val npc = setUp("man")
            random.next = 0 // under 550 in 1000: the effect
            land(deps, npc, shoot(deps, npc))
            assertEquals(BoltEffectRules.EMERALD_POISON * 5, WeaponPoison.severityOf(npc), "poisoned at 5 (severity 25)")
        }

    @Test
    fun GameTestState.`no proc, no poison`() =
        runInjectedGameTest(Deps::class, EmeraldModule, *SCRIPTS) { deps ->
            val npc = setUp("man")
            random.next = 999 // over 550 in 1000
            land(deps, npc, shoot(deps, npc))
            assertNull(WeaponPoison.severityOf(npc))
        }

    @Test
    fun GameTestState.`a poison-immune npc isn't poisoned by an emerald proc`() =
        runInjectedGameTest(Deps::class, EmeraldModule, *SCRIPTS) { deps ->
            val corp = setUp("corp_beast")
            random.next = 0
            land(deps, corp, shoot(deps, corp))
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
        npc.hitpoints = 1000
        // A sure hit: the emerald rolls only on a successful one.
        PlayerAccuracyOverrides.registerSureHit(OWNER) { _, _ -> true }
        return npc
    }

    private fun GameTestScope.shoot(deps: Deps, npc: Npc): Int {
        val attack = CombatAttack.Ranged(InvObj(obj("xbows_crossbow_runite")), type = null, style = null)
        return deps.bolts.rollDamage(player, npc, attack, obj(EMERALD), clientDelay = 0, serverDelay = 1)
    }

    private fun GameTestScope.land(deps: Deps, npc: Npc, damage: Int) {
        deps.attacks.queueRangedHit(player, npc, obj(EMERALD), damage, clientDelay = 0, hitDelay = 1)
        advance(ticks = 3)
    }

    private fun GameTestScope.obj(name: String): UnpackedObjType = objTypes.values.first { it.internalName == name }

    private object EmeraldModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
        }
    }

    private companion object {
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
