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
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The Deranged archaeologist (specs/deranged_archaeologist.toml) with the real combat scripts: his
 * "Learn to Read!" books (aoe_target with direct_damage), forced through
 * [BossSpecEngine.forceSpecial]. Standing still is hit; running 6 tiles off is not (Wiki: run in a
 * straight line out of the 9x9).
 */
@Execution(ExecutionMode.SAME_THREAD)
class DerangedArchaeologistFightTest {
    class Deps @Inject constructor(val ai: AiPlayerInteractions)

    @Test
    fun GameTestState.`learn to read hits a player who stays on the marked tile`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            // Protect from Missiles blocks his books, and he only punches when adjacent: only the books can hurt.
            VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
            BossSpecEngine.fired.clear()
            BossSpecEngine.forceSpecial = "learn_to_read"
            try {
                boss.opPlayer2(player, deps.ai)
                advanceUntil({ player.hitpoints < PLAYER_HP }, timeoutTicks = FIGHT_TICKS) {
                    "no book hit a player standing still; ${state(boss)} fired=${BossSpecEngine.fired}"
                }
            } finally {
                BossSpecEngine.forceSpecial = null
            }
            assertTrue("deranged_archaeologist:learn_to_read" in BossSpecEngine.fired) { "fired=${BossSpecEngine.fired}" }
        }

    @Test
    fun GameTestState.`running off the marked tiles dodges learn to read`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
            BossSpecEngine.fired.clear()
            BossSpecEngine.forceSpecial = "learn_to_read"
            try {
                boss.opPlayer2(player, deps.ai)
                advanceUntil({ "deranged_archaeologist:learn_to_read" in BossSpecEngine.fired }, timeoutTicks = FIGHT_TICKS) {
                    "learn to read never fired; ${state(boss)} fired=${BossSpecEngine.fired}"
                }
            } finally {
                BossSpecEngine.forceSpecial = null
            }
            // Every book lands within spread 2 (+ radius 1) of the thrown-at tile: 6 tiles is clear.
            player.placeAt(player.coords.translate(0, DODGE))
            val hp = player.hitpoints
            advance(ticks = LAND_WAIT)
            assertTrue(player.hitpoints == hp) { "hit after dodging ($hp -> ${player.hitpoints}); ${state(boss)}" }
        }

    private fun GameTestScope.setUp(): Npc {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == "fossil_crazy_archaeologist" }
        val boss = spawnNpc(player.coords.translate(-type.size - GAP, 0), type)
        boss.infoProtocol = ObservedNpcInfo
        BossArenas.adopt(boss)
        return boss
    }

    private fun GameTestScope.obj(name: String) = objTypes.values.first { it.internalName == name }

    private fun GameTestScope.state(boss: Npc): String =
        "player hp=${player.hitpoints} at ${player.coords}; boss hp=${boss.hitpoints} at ${boss.coords}"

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
        const val PLAYER_HP = 99
        const val GAP = 3
        const val FIGHT_TICKS = 40
        const val DODGE = 6
        const val LAND_WAIT = 8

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
                BossSpecEngineScript::class,
            )
    }
}
