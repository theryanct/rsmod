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
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.thermy.ThermyFight
import org.rsmod.content.bosses.thermy.ThermyScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The Thermonuclear smoke devil with the real combat scripts: its smoke goes through Protect from
 * Missiles and lands for at most 8.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ThermyFightTest {
    class Deps @Inject constructor()

    @Test
    fun GameTestState.`its smoke goes through Protect from Missiles, max 8`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) {
            val boss = setUp()
            VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
            player.opNpc2(boss)
            var lowest = player.hitpoints
            var biggest = 0
            repeat(ATTACK_TICKS) {
                val before = player.hitpoints
                advance(ticks = 1)
                biggest = maxOf(biggest, before - player.hitpoints)
                lowest = minOf(lowest, player.hitpoints)
                if (player.hitpoints < 30) player.setCurrentLevel(stats.hitpoints, 99)
            }
            assertTrue(ThermyFight.attacks > 0) { "it never attacked: ${state(boss)}" }
            assertTrue(lowest < 99) { "no damage through Protect from Missiles in ${ThermyFight.attacks} attacks: ${state(boss)}" }
            assertTrue(biggest <= ThermyScript.MAX_HIT) { "a hit of $biggest (max ${ThermyScript.MAX_HIT})" }
        }

    private fun GameTestScope.setUp(): Npc {
        ThermyFight.reset()
        for (dx in -24..24 step 8) for (dz in -24..24 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
        player.placeAt(SPAWN.translate(5, 0))
        player.setBossAutoPrayer(false)
        for (stat in listOf(stats.attack, stats.strength, stats.defence, stats.hitpoints, stats.prayer, stats.slayer)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        advance(ticks = 2)
        val type = npcTypes.values.first { it.internalName == ThermyScript.BOSS }
        val boss = spawnNpc(SPAWN, type)
        boss.infoProtocol = ObservedNpcInfo
        BossArenas.adopt(boss)
        return boss
    }

    private fun GameTestScope.state(boss: Npc): String =
        "player hp=${player.hitpoints} at ${player.coords}, boss hp=${boss.hitpoints} at ${boss.coords} " +
            "interaction=${boss.interaction} attacks=${ThermyFight.attacks}"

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
        val SPAWN = CoordGrid(2360, 9452, 0)
        const val ATTACK_TICKS = 60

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
                ThermyScript::class,
            )
    }
}
