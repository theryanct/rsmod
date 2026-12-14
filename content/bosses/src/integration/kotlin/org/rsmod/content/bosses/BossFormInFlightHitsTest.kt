package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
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
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.kq.KalphiteQueenScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.bosses.vetion.VetionFight
import org.rsmod.content.bosses.vetion.VetionScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Today's behaviour (#1219, no Wiki source either way): a hit in flight when the Kalphite Queen's or
 * Vet'ion's first form dies waits out the form change, then lands once on the new full-health form,
 * and the boss does not die a second time. Pinned so that changing it is a deliberate decision.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BossFormInFlightHitsTest {
    class Deps @Inject constructor()

    @Test
    fun GameTestState.`an in-flight hit lands once on the airborne form of the kalphite queen`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, KalphiteQueenScript::class) { _ ->
            val queen = killWithHitInFlight("kalphite_queen")
            assertLandsOnce(queen, "kalphite_flyingqueen")
        }

    @Test
    fun GameTestState.`an in-flight hit lands once on the enraged form of vetion`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossSpecEngineScript::class, VetionScript::class) { _ ->
            val rises = VetionFight.rises
            val boss = killWithHitInFlight("vetion")
            assertLandsOnce(boss, "vetion_2")
            assertTrue(VetionFight.rises == rises + 1) { "rises ${VetionFight.rises - rises}, not 1" }
        }

    /** Kills [name]'s first form with a 1-tick hit while a [IN_FLIGHT] hit is 3 ticks out. */
    private fun GameTestScope.killWithHitInFlight(name: String): Npc {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        for (stat in listOf(stats.hitpoints, stats.defence, stats.prayer)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == name }
        val boss = spawnNpc(player.coords.translate(-type.size - 1, 0), type)
        boss.infoProtocol = ObservedNpcInfo
        BossArenas.adopt(boss)
        boss.heroPoints(player, boss.baseHitpointsLvl)
        boss.queueHit(player, 1, HitType.Typeless, boss.baseHitpointsLvl)
        boss.queueHit(player, 3, HitType.Typeless, IN_FLIGHT)
        return boss
    }

    private fun GameTestScope.assertLandsOnce(boss: Npc, form: String) {
        var ticks = 0
        while ((boss.transmog == null || boss.isDelayed) && ticks < CHANGE_TICKS) {
            player.setCurrentLevel(stats.hitpoints, 99)
            advance(ticks = 1)
            ticks++
        }
        repeat(SETTLE) {
            player.setCurrentLevel(stats.hitpoints, 99)
            advance(ticks = 1)
        }
        assertTrue(boss.visType.internalName == form) { "form ${boss.visType.internalName}, not $form" }
        assertTrue(boss.hitpoints == boss.baseHitpointsLvl - IN_FLIGHT) {
            "the in-flight $IN_FLIGHT hit: hp ${boss.hitpoints}/${boss.baseHitpointsLvl} (once = ${boss.baseHitpointsLvl - IN_FLIGHT})"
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
            install(PrayerModule())
        }
    }

    private companion object {
        val SPOT = CoordGrid(6400, 6400)
        const val IN_FLIGHT = 7
        /** KQ's whole transform is 20 ticks (KalphiteQueen TRANSFORM_TICKS); Vet'ion's rise 4. */
        const val CHANGE_TICKS = 30
        /** Ticks after the change for the held hit to land (diag run 49340317488: within 1). */
        const val SETTLE = 3

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> =
            Class.forName("org.rsmod.api.combat.scripts.$name").kotlin as KClass<out PluginScript>

        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(
                script("PvNCombatScript"),
                script("NvPCombatScript"),
                script("NpcRetaliateScript"),
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
                NpcHitScript::class,
                PlayerHitScript::class,
                NpcDeathScript::class,
                PrayerTabScript::class,
                BossToolkitScript::class,
            )
    }
}
