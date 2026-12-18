package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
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
 * 2026-12-08: an 18 s server stall during a Dharok fight ("npc phase 11 s"). The same cycle's other
 * phases were slow too (playerpost 3.5 s, players 2.2 s) and multi-second stalls hit unrelated
 * phases on other days, so it looks like the host, not the brother. This pins the code side:
 * Dharok fought at low health (his max-hit scaling path) with the real combat scripts costs only
 * milliseconds per tick; a regression that put an O(map) search or a runaway loop in his per-tick
 * path would trip it.
 *
 * Load-robust (a full parallel suite once had one 1318 ms tick, p99 19 ms: a host or GC pause):
 * one fight is timed in [REPEATS] windows of [TICKS_PER_REPEAT] ticks, and [timingFailure] fails
 * when any tick reaches [CEILING_MS] (a stall the size of the 18 s one, even once), when the p99
 * over all ticks reaches [MAX_TICK_MS] (more than 1% of ticks slow), or when every window has a tick
 * at or over [MAX_TICK_MS] (a slow tick that keeps coming back). A single sub-ceiling pause passes.
 * The must-fail tests keep an injected 18 s stall red, in the real fight and in the verdict alone.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BarrowsFightTimingTest {
    class Deps @Inject constructor(val ai: AiPlayerInteractions)

    @Test
    fun GameTestState.`a Dharok fight at low health keeps every tick well under the stall size`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val (repeats, summary) = fight(deps, injectedStallMs = 0)
            assertNull(timingFailure(repeats)) { "${timingFailure(repeats)}; $summary" }
        }

    @Test
    fun GameTestState.`must fail - one 18 s stall injected into the fight is caught`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val (repeats, summary) = fight(deps, injectedStallMs = STALL_MS)
            assertNotNull(timingFailure(repeats)) { "an injected ${STALL_MS}ms stall passed; $summary" }
        }

    @Test
    fun `the verdict fails a huge stall, a slow p99 or a recurring slow tick, and passes one pause`() {
        val normal = LongArray(TICKS_PER_REPEAT) { 5 * MS }
        fun withSlow(ms: Long, count: Int = 1) =
            normal.copyOf().also { for (i in 0 until count) it[i * (TICKS_PER_REPEAT / count)] = ms * MS }
        // The reported 18 s stall, once: red (ceiling).
        assertNotNull(timingFailure(listOf(withSlow(STALL_MS)) + List(REPEATS - 1) { normal }))
        // The CI pause seen (1318 ms), once: green.
        assertNull(timingFailure(listOf(withSlow(1318)) + List(REPEATS - 1) { normal }))
        // Ten slow ticks in one window only (over 1% of 600): red on the p99 alone.
        assertNotNull(timingFailure(listOf(withSlow(MAX_TICK_MS, count = 10)) + List(REPEATS - 1) { normal }))
        // One slow (sub-ceiling) tick in every window: red on the recurrence alone.
        assertNotNull(timingFailure(List(REPEATS) { withSlow(1318) }))
        assertNull(timingFailure(List(REPEATS) { normal }))
    }

    /**
     * One fight, timed in [REPEATS] windows of [TICKS_PER_REPEAT] ticks. [injectedStallMs] > 0
     * sleeps that long inside one timed tick of the first window (the must-fail).
     */
    private fun GameTestScope.fight(deps: Deps, injectedStallMs: Long): Pair<List<LongArray>, String> {
        val boss = setUp()
        boss.opPlayer2(player, deps.ai)
        var hits = 0
        val repeats =
            List(REPEATS) { window ->
                val nanos = LongArray(TICKS_PER_REPEAT)
                for (tick in 0 until TICKS_PER_REPEAT) {
                    if (tick % REENGAGE == 0) player.opNpc2(boss)
                    val start = System.nanoTime()
                    advance(ticks = 1)
                    if (injectedStallMs > 0 && window == 0 && tick == TICKS_PER_REPEAT / 2) Thread.sleep(injectedStallMs)
                    nanos[tick] = System.nanoTime() - start
                    if (player.hitpoints < PLAYER_HP) hits++
                    // Keep both alive; he stays at 10% so the missing-hitpoints scaling is in play.
                    player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                    boss.hitpoints = boss.baseHitpointsLvl / 10
                }
                nanos
            }
        val total = REPEATS * TICKS_PER_REPEAT
        assertTrue(hits >= MIN_HITS) { "Dharok barely fought ($hits damaged ticks in $total): the timing means nothing; ${state(boss)}" }
        val maxes = repeats.map { r -> r.max() / MS }
        return repeats to "per-repeat max ${maxes}ms, p99 ${p99Ms(repeats)}ms over $total ticks; hits=$hits ${state(boss)}"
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
        const val REPEATS = 3
        const val TICKS_PER_REPEAT = 200
        const val REENGAGE = 20
        const val MIN_HITS = 10
        const val MS = 1_000_000L
        /** The reported stall was 11 000 ms in the npc phase; a healthy tick is single-digit ms. */
        const val MAX_TICK_MS = 750L
        /** The reported stall (18 s across the cycle), injected by the must-fail. */
        const val STALL_MS = 18_000L
        /**
         * Any single tick this slow fails, even once: well under the 11 s npc phase of the reported
         * stall, well over the 1318 ms host pause seen under load.
         */
        const val CEILING_MS = 5_000L

        fun p99Ms(repeats: List<LongArray>): Long {
            val sorted = repeats.flatMap { it.asList() }.sorted()
            return sorted[(sorted.size * 99) / 100] / MS
        }

        /** Null when the timing passes; otherwise why it failed. */
        fun timingFailure(repeats: List<LongArray>): String? {
            val maxes = repeats.map { it.max() / MS }
            if (maxes.any { it >= CEILING_MS }) return "a tick stalled ${maxes.max()}ms >= ${CEILING_MS}ms"
            val p99 = p99Ms(repeats)
            if (p99 >= MAX_TICK_MS) return "p99 ${p99}ms >= ${MAX_TICK_MS}ms: over 1% of ticks are slow"
            if (maxes.all { it >= MAX_TICK_MS }) return "a slow tick in every window (max ${maxes}ms >= ${MAX_TICK_MS}ms)"
            return null
        }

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
