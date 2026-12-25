package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.spec.SpecEffect
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossAttackLimits
import org.rsmod.content.bosses.toolkit.BossMovesScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.game.queue.WorldQueueList
import org.rsmod.map.CoordGrid

/**
 * Lasting pools and bleeds (BossMoves) tick once a tick for every fight at once. They used to queue themselves on the
 * world queue again from inside its walk; the walk reads each node's next as it reaches it, so two such loops (two
 * fights' pools, a pool and a bleed) followed each other for ever and the cycle never ended: these tests hung, hence
 * each one's timeout. Each player here is hurt once a tick, no more, for several ticks.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BossLastingTicksTest {
    class Deps @Inject constructor(val moves: BossMovesScript, val queues: WorldQueueList)

    @Test
    @Timeout(value = TIMEOUT_SECONDS, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun GameTestState.`the pools of two bosses at once each hurt their player once a tick`() =
        runInjectedGameTest(Deps::class, Module, PlayerHitScript::class, BossMovesScript::class) { deps ->
            val first = spawnBoss(BOSS_A)
            val second = spawnBoss(BOSS_B)
            val one = fighter(player, PLAYER_A)
            val two = fighter(registerPlayer(coords = PLAYER_B), PLAYER_B)
            val spec = BossSpecLoader.parseText("pool", SPEC)
            deps.moves.startMove(spec, first, one, SpecEffect("lasting_pool", POOL))
            deps.moves.startMove(spec, second, two, SpecEffect("lasting_pool", POOL))
            val hits = countHits(deps, listOf(one, two))
            for (p in listOf(one, two)) {
                val byCycle = hits[p].orEmpty()
                check(byCycle.size >= MIN_HURT_TICKS) { "${p.coords}: hurt on ${byCycle.size} ticks, not $MIN_HURT_TICKS or more: $hits" }
                check(byCycle.values.all { it == 1 }) { "${p.coords}: hits by cycle $byCycle" }
            }
        }

    @Test
    @Timeout(value = TIMEOUT_SECONDS, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun GameTestState.`a pool and a bleed at once each hurt their player once a tick`() =
        runInjectedGameTest(Deps::class, Module, PlayerHitScript::class, BossMovesScript::class) { deps ->
            val boss = spawnBoss(BOSS_A)
            val pooled = fighter(player, PLAYER_A)
            val bleeding = fighter(registerPlayer(coords = PLAYER_B), PLAYER_B)
            val spec = BossSpecLoader.parseText("pool", SPEC)
            deps.moves.startMove(spec, boss, pooled, SpecEffect("lasting_pool", POOL))
            // Every tick, for longer than the check: a bleed that hurts once a tick standing still.
            deps.moves.startBleed(bleeding, damage = 1, every = 1, ticks = CHECK_TICKS + POOL_FORMS + 2)
            val hits = countHits(deps, listOf(pooled, bleeding))
            for (p in listOf(pooled, bleeding)) {
                val byCycle = hits[p].orEmpty()
                check(byCycle.size >= MIN_HURT_TICKS) { "${p.coords}: hurt on ${byCycle.size} ticks, not $MIN_HURT_TICKS or more: $hits" }
                check(byCycle.values.all { it == 1 }) { "${p.coords}: hits by cycle $byCycle" }
            }
        }

    /** A bleed ends when its time is up and with a logout; a pool hurts from the tick after it forms, until its end. */
    @Test
    @Timeout(value = TIMEOUT_SECONDS, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun GameTestState.`a pool ends with its ticks and a bleed with its time`() =
        runInjectedGameTest(Deps::class, Module, PlayerHitScript::class, BossMovesScript::class) { deps ->
            val boss = spawnBoss(BOSS_A)
            val pooled = fighter(player, PLAYER_A)
            val bleeding = fighter(registerPlayer(coords = PLAYER_B), PLAYER_B)
            val spec = BossSpecLoader.parseText("pool", SPEC)
            deps.moves.startMove(spec, boss, pooled, SpecEffect("lasting_pool", POOL))
            deps.moves.startBleed(bleeding, damage = 1, every = 1, ticks = BLEED_TICKS)
            val hits = countHits(deps, listOf(pooled, bleeding), ticks = POOL_FORMS + POOL_TICKS + 3)
            val pool = hits[pooled].orEmpty()
            // delay_ticks 1, then `ticks` 10: hurt on ticks 1..9 after it forms (the tick it forms it doesn't).
            check(pool.size == POOL_TICKS - 1) { "the pool hurt on ${pool.size} ticks, not ${POOL_TICKS - 1}: $pool" }
            check(deps.moves.poolTiles(boss).isEmpty()) { "pool tiles left: ${deps.moves.poolTiles(boss)}" }
            val bleed = hits[bleeding].orEmpty()
            check(bleed.size == BLEED_TICKS) { "the bleed hurt on ${bleed.size} ticks, not $BLEED_TICKS: $bleed" }
        }

    /** A bleed that is still running at a logout ends there: it never hits the player again, before or after the relog. */
    @Test
    @Timeout(value = TIMEOUT_SECONDS, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun GameTestState.`a bleed ends with a logout and never hits after the relog`() =
        runInjectedGameTest(Deps::class, Module, PlayerHitScript::class, BossMovesScript::class) { deps ->
            val bleeding = fighter(player, PLAYER_A)
            deps.moves.startBleed(bleeding, damage = 1, every = 1, ticks = BLEED_TICKS * 4)
            val before = countHits(deps, listOf(bleeding), ticks = BLEED_TICKS)[bleeding].orEmpty()
            check(before.size >= BLEED_TICKS - 1) { "the bleed hurt on ${before.size} ticks before the logout: $before" }
            val back = relog(bleeding)
            back.placeAt(PLAYER_A)
            val after = countHits(deps, listOf(bleeding, back), ticks = BLEED_TICKS * 4)
            check(after.isEmpty()) { "the bleed hit after the logout: $after" }
        }

    /** [ticks] ticks, a world queue of the test's own after the others every tick: Typeless hits by player and cycle. */
    private fun GameTestScope.countHits(deps: Deps, on: List<Player>, ticks: Int = POOL_FORMS + CHECK_TICKS): Map<Player, Map<Int, Int>> {
        val hits = HashMap<Player, HashMap<Int, Int>>()
        val previous = CombatHooks.listener
        CombatHooks.listener =
            object : CombatListener {
                override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
                    if (target is Player && on.any { it === target } && hit.type == HitType.Typeless) {
                        hits.getOrPut(target) { HashMap() }.merge(mapClock.cycle, 1, Int::plus)
                    }
                }

                override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {}

                override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {}

                override fun attackDelay(player: Player, cycles: Int) {}

                override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {}
            }
        // Each stays on their tile (their pool's), whatever a hit makes them do.
        val tiles = on.map { it.coords }
        try {
            repeat(ticks) {
                for ((p, tile) in on.zip(tiles)) {
                    p.setCurrentLevel(stats.hitpoints, 99)
                    p.placeAt(tile)
                }
                deps.queues.add(1) {}
                advance(ticks = 1)
            }
        } finally {
            CombatHooks.listener = previous
        }
        return hits
    }

    private fun GameTestScope.fighter(p: Player, at: CoordGrid): Player {
        allocZoneCollision(at)
        p.placeAt(at)
        p.setBaseLevel(stats.hitpoints, 99)
        p.setCurrentLevel(stats.hitpoints, 99)
        return p
    }

    /** The made-up spec's npc at [at] on an empty test map, as if his arena spawned him; he doesn't attack. */
    private fun GameTestScope.spawnBoss(at: CoordGrid): Npc {
        for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(at.translate(dx, dz))
        advance(ticks = 2)
        val boss = spawnNpc(at, npcTypes.values.first { it.internalName == MAIN })
        BossArenas.adopt(boss)
        BossAttackLimits.limit(boss, emptySet())
        return boss
    }

    private object Module : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
            install(PrayerModule())
        }
    }

    private companion object {
        /** A failing run hangs: well past a passing one. */
        const val TIMEOUT_SECONDS = 120L

        const val MAIN = "duke_sucellus_awake"

        /** Two bosses and their players, far apart (a fight each, as in two rooms). */
        val BOSS_A = CoordGrid(3100, 6452)
        val PLAYER_A = CoordGrid(3100, 6440)
        val BOSS_B = CoordGrid(3164, 6452)
        val PLAYER_B = CoordGrid(3164, 6440)

        const val POOL_FORMS = 2
        const val POOL_TICKS = 10
        const val CHECK_TICKS = 6
        const val MIN_HURT_TICKS = 4
        const val BLEED_TICKS = 5

        /** A pool on the player's tile a tick later, 1 a tick for 10 ticks (the old keys only). */
        val POOL: Map<String, Any?> = mapOf("loc" to "ghorrock_stone01_pillar06", "delay_ticks" to 1, "ticks" to POOL_TICKS, "damage" to listOf(1, 1))

        val SPEC: String =
            "key = \"pool\"\ndisplay = \"Pool\"\nindex = 97\nkc_key = \"keys\"\nwiki_page = \"Keys\"\nhooks = [\"spec_attacks\"]\n" +
                "[npc]\nmain = \"$MAIN\"\n[stats.normal]\nhitpoints = 485\n" +
                "[[attacks]]\nname = \"magic\"\nstyle = \"magic\"\nmax_hit = 48\nrange = 10\nspeed = 5\n" +
                "[[specials]]\nname = \"gas\"\ntrigger = { on_attack_percent = 100 }\n" +
                "[[specials.effects]]\neffect = \"lasting_pool\"\n" +
                "params = { loc = \"ghorrock_stone01_pillar06\", delay_ticks = 1, ticks = $POOL_TICKS, damage = [1, 1] }\n"
    }
}
