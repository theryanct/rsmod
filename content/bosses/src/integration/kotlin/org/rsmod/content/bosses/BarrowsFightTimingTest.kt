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
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossArenas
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
 * Ryan 2026-12-08: an 18 s server stall during the Dharok fight ("npc phase 11 s"). The same
 * cycle's other phases were slow too (playerpost 3.5 s, players 2.2 s) and multi-second stalls
 * hit unrelated phases on other days, so it looks like the host, not the brother. This pins the
 * code side: Dharok fought for [TICKS] ticks at low health (his max-hit scaling path) with the
 * real combat scripts costs only milliseconds per tick; a regression that put an O(map) search or
 * a runaway loop in his per-tick path would trip it.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BarrowsFightTimingTest {
    class Deps @Inject constructor(val ai: AiPlayerInteractions)

    @Test
    fun GameTestState.`a Dharok fight at low health keeps every tick well under the stall size`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            boss.opPlayer2(player, deps.ai)
            val nanos = LongArray(TICKS)
            var hits = 0
            for (tick in 0 until TICKS) {
                if (tick % REENGAGE == 0) player.opNpc2(boss)
                val start = System.nanoTime()
                advance(ticks = 1)
                nanos[tick] = System.nanoTime() - start
                // Keep both alive; he stays at 10% so the missing-hitpoints scaling is in play.
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                boss.hitpoints = boss.baseHitpointsLvl / 10
                if (player.hitpoints < PLAYER_HP) hits++
            }
            val sorted = nanos.sorted()
            val maxMs = sorted.last() / 1_000_000
            val p99Ms = sorted[(TICKS * 99) / 100] / 1_000_000
            val meanMs = nanos.sum() / TICKS / 1_000_000
            assertTrue(hits >= MIN_HITS) { "Dharok barely fought ($hits damaged ticks in $TICKS): the timing means nothing; ${state(boss)}" }
            assertTrue(maxMs < MAX_TICK_MS) { "slowest tick ${maxMs}ms (p99 ${p99Ms}ms, mean ${meanMs}ms) over $TICKS ticks; hits=$hits ${state(boss)}" }
        }

    private fun GameTestScope.setUp(): Npc {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == "barrows_dharok" }
        val boss = spawnNpc(player.coords.translate(-type.size, 0), type)
        boss.infoProtocol = ObservedNpcInfo
        BossArenas.adopt(boss)
        return boss
    }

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
        const val TICKS = 600
        const val REENGAGE = 20
        const val MIN_HITS = 10
        /** Ryan's stall was 11 000 ms in the npc phase; a healthy tick is single-digit ms. */
        const val MAX_TICK_MS = 750L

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
