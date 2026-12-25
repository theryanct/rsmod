package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import java.io.File
import kotlin.random.Random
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
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.AoeTarget
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossAttackRules
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The Deranged archaeologist (specs/deranged_archaeologist.toml) with the real combat scripts, and `aoe_target`'s opt-in
 * keys he is the only one to use ([AoeTarget]: distinct, edge_damage, split, lands_after_death). "Learn to Read!" is
 * forced through [BossSpecEngine.forceSpecial]. Each key: what it does, what happens without it (the Crazy archaeologist,
 * who has none of them, keeps the old way) and what is refused.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DerangedArchaeologistFightTest {
    class Deps @Inject constructor(val ai: AiPlayerInteractions)

    @Test
    fun GameTestState.`learn to read hits a player who stays on his tile`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(DERANGED)
            // Protect from Missiles blocks his books, and he only punches beside him: only the special can hurt.
            VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
            forced {
                boss.opPlayer2(player, deps.ai)
                advanceUntil({ player.hitpoints < PLAYER_HP }, timeoutTicks = FIGHT_TICKS) {
                    "no book hit a player standing still; ${state(boss)} fired=${BossSpecEngine.fired}"
                }
            }
            assertTrue(FIRED in BossSpecEngine.fired) { "fired=${BossSpecEngine.fired}" }
        }

    /** distinct + split: three tiles, the first the player's, none twice; then two more around it, on none of them. */
    @Test
    fun GameTestState.`the three books land on three tiles and the first bursts into two more on other tiles`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(DERANGED)
            VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
            val at = player.coords
            val splits = BossSpecEngine.aoeSplits
            BossSpecEngine.aoeThrows.clear()
            forced {
                boss.opPlayer2(player, deps.ai)
                advanceUntil({ FIRED in BossSpecEngine.fired }, timeoutTicks = FIGHT_TICKS) { "never fired; ${state(boss)}" }
            }
            advanceUntil({ BossSpecEngine.aoeSplits > splits }, timeoutTicks = LAND_TICKS + 2) {
                "the first book never burst; throws=${BossSpecEngine.aoeThrows}"
            }
            val (first, split) = BossSpecEngine.aoeThrows.take(2).also { check(it.size == 2) { "throws=${BossSpecEngine.aoeThrows}" } }
            assertTrue(first.size == 3 && first.toSet().size == 3 && first[0] == at) { "first throw $first (the player at $at)" }
            assertTrue(first.all { it.chebyshevDistance(at) <= SPREAD }) { "a book beyond spread $SPREAD of $at: $first" }
            assertTrue(split.size == 2 && split.toSet().size == 2 && split.none { it in first }) { "the burst $split onto $first" }
            assertTrue(split.all { it.chebyshevDistance(first[0]) <= SPREAD }) { "a burst book beyond spread $SPREAD: $split" }
        }

    /** Every book, the burst's too, is within spread 2 + radius 1 of the player's tile: 8 tiles off is clear. */
    @Test
    fun GameTestState.`walking eight tiles away dodges every book, the burst's too`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(DERANGED)
            VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
            val splits = BossSpecEngine.aoeSplits
            forced {
                boss.opPlayer2(player, deps.ai)
                advanceUntil({ FIRED in BossSpecEngine.fired }, timeoutTicks = FIGHT_TICKS) { "never fired; ${state(boss)}" }
            }
            player.placeAt(player.coords.translate(0, DODGE))
            val hp = player.hitpoints
            advance(ticks = LAND_TICKS + SPLIT_TICKS + 2)
            assertTrue(BossSpecEngine.aoeSplits > splits) { "the first book never burst" }
            assertTrue(player.hitpoints == hp) { "hit after walking away ($hp -> ${player.hitpoints}); ${state(boss)}" }
        }

    /** lands_after_death: killed between the throw and the landing, his books still land and burst. */
    @Test
    fun GameTestState.`his books land and burst even if he dies first`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(DERANGED)
            VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
            forced {
                boss.opPlayer2(player, deps.ai)
                advanceUntil({ FIRED in BossSpecEngine.fired }, timeoutTicks = FIGHT_TICKS) { "never fired; ${state(boss)}" }
            }
            val landings = BossSpecEngine.aoeLandings
            val splits = BossSpecEngine.aoeSplits
            boss.hitpoints = 0
            advance(ticks = LAND_TICKS + SPLIT_TICKS + 2)
            assertTrue(BossSpecEngine.aoeLandings - landings == 2) {
                "landings after his death: ${BossSpecEngine.aoeLandings - landings} (want the three books and the burst: 2)"
            }
            assertTrue(BossSpecEngine.aoeSplits - splits == 1) { "bursts after his death: ${BossSpecEngine.aoeSplits - splits}" }
        }

    /** Without lands_after_death (the Crazy archaeologist): killed between the throw and the landing, nothing lands. */
    @Test
    fun GameTestState.`without lands_after_death nothing lands once he is dead`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(CRAZY)
            VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
            BossSpecEngine.fired.clear()
            BossSpecEngine.alwaysTrigger = true
            try {
                boss.opPlayer2(player, deps.ai)
                advanceUntil({ CRAZY_RAIN in BossSpecEngine.fired }, timeoutTicks = FIGHT_TICKS) { "the rain never fired; ${state(boss)}" }
            } finally {
                BossSpecEngine.alwaysTrigger = false
            }
            val landings = BossSpecEngine.aoeLandings
            boss.hitpoints = 0
            advance(ticks = LAND_TICKS + 2)
            assertTrue(BossSpecEngine.aoeLandings == landings) { "the Crazy archaeologist's rain landed after his death" }
        }

    /**
     * edge_damage and stacking in the world: the player steps onto a tile beside two of the three books (on none of
     * them) before they land; each book beside him queues its own edge hit (at most 18), and his hitpoints drop by
     * them. A roll can be 0, so it is tried with a new archaeologist until the books took some hitpoints.
     */
    @Test
    fun GameTestState.`two books beside the player each take his hitpoints with an edge hit`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            var shown = false
            var tries = 0
            while (!shown && tries++ < ATTEMPTS) {
                val (boss, books) = fireOnce(deps)
                val beside = besideTwo(books)
                if (beside == null) {
                    finish(boss)
                    continue
                }
                player.placeAt(beside)
                val hp = player.hitpoints
                val hits = TypelessHits.during(player) { advance(ticks = LAND_TICKS + 2) }
                val want = AoeTarget.edgeHits(beside, books, 1, 0..56, 0..18)
                check(want.size >= 2 && want.all { it == 0..18 }) { "the tile picked $beside is not beside two books $books: $want" }
                assertTrue(hits.size == want.size && hits.all { it in 0..18 }) { "edge hits $hits at $beside, books $books (want ${want.size} of 0..18)" }
                assertTrue(hp - player.hitpoints >= hits.sum()) { "hitpoints $hp -> ${player.hitpoints} after the hits $hits" }
                shown = hits.sum() > 0
                finish(boss)
            }
            assertTrue(shown) { "in $ATTEMPTS throws no two books beside the player took any of his hitpoints" }
        }

    /** lands_after_death in the world: he dies between the throw and the landing; the books still take the player's hitpoints. */
    @Test
    fun GameTestState.`books thrown before his death still take the player's hitpoints`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            var shown = false
            var tries = 0
            while (!shown && tries++ < ATTEMPTS) {
                val (boss, books) = fireOnce(deps)
                boss.hitpoints = 0
                val hp = player.hitpoints
                val hits = TypelessHits.during(player) { advance(ticks = LAND_TICKS + 2) }
                assertTrue(hits.isNotEmpty()) { "no book hit the player on ${player.coords} after his death; books $books" }
                assertTrue(hp - player.hitpoints >= hits.sum()) { "hitpoints $hp -> ${player.hitpoints} after the hits $hits" }
                shown = hits.sum() > 0
                finish(boss)
            }
            assertTrue(shown) { "in $ATTEMPTS throws no book that landed after his death took any of the player's hitpoints" }
        }

    /** The live server keeps throwing: [BossSpecEngine.aoeThrows] keeps only the last [BossSpecEngine.AOE_THROWS_KEPT]. */
    @Test
    fun `the recorded throws stay short`() {
        BossSpecEngine.aoeThrows.clear()
        repeat(BossSpecEngine.AOE_THROWS_KEPT + 9) { BossSpecEngine.recordThrow(listOf(CoordGrid(3200 + it, 3200))) }
        check(BossSpecEngine.aoeThrows.size == BossSpecEngine.AOE_THROWS_KEPT) { "${BossSpecEngine.aoeThrows.size} kept" }
        check(BossSpecEngine.aoeThrows.last() == listOf(CoordGrid(3200 + BossSpecEngine.AOE_THROWS_KEPT + 8, 3200))) { "the newest is gone" }
        BossSpecEngine.aoeThrows.clear()
    }

    /** edge_damage: each book its own tile and the eight beside it; two books on one tile stack. Without it: one area. */
    @Test
    fun `each book hits its tile and the tiles beside it, and two books stack`() {
        val at = CoordGrid(3200, 3200)
        val damage = 0..56
        val edge = 0..18
        check(AoeTarget.edgeHits(at, listOf(at), 1, damage, edge) == listOf(damage)) { "on the book's own tile" }
        check(AoeTarget.edgeHits(at, listOf(at.translate(1, 1)), 1, damage, edge) == listOf(edge)) { "on a diagonal beside it" }
        check(AoeTarget.edgeHits(at, listOf(at.translate(2, 0)), 1, damage, edge).isEmpty()) { "two tiles off" }
        check(AoeTarget.edgeHits(at, listOf(at.translate(0, 0, 1)), 1, damage, edge).isEmpty()) { "another level" }
        // The Wiki's 92: his own tile and two books beside it.
        val stacked = AoeTarget.edgeHits(at, listOf(at, at.translate(1, 0), at.translate(-1, 1)), 1, damage, edge)
        check(stacked == listOf(damage, edge, edge) && stacked.sumOf { it.last } == MAX_TOTAL) { "stacked $stacked" }
        check(AoeTarget.range(null) == null) { "without edge_damage no per-book hits: the old one-area way" }
    }

    /** distinct: over many rolls never a tile twice, the first on the player's; the burst never on an excluded tile. */
    @Test
    fun `distinct landings never repeat a tile and keep off the tiles already hit`() {
        val at = CoordGrid(3200, 3200)
        repeat(500) { seed ->
            val rng = Random(seed)
            val first = AoeTarget.distinctLandings(at, 3, SPREAD, onFrom = true, exclude = emptySet()) { rng.nextInt(it) }
            check(first.size == 3 && first.toSet().size == 3 && first[0] == at) { "seed $seed: $first" }
            val burst = AoeTarget.distinctLandings(at, 2, SPREAD, onFrom = false, exclude = first.toSet()) { rng.nextInt(it) }
            check(burst.size == 2 && burst.toSet().size == 2 && burst.none { it in first }) { "seed $seed: $burst after $first" }
        }
        // Fewer tiles than asked: as many as there are, none twice.
        val few = AoeTarget.distinctLandings(at, 30, 1, onFrom = true, exclude = emptySet()) { 0 }
        check(few.size == 9 && few.toSet().size == 9) { "spread 1 holds 9 tiles: $few" }
    }

    /**
     * His spec reads the Wiki's numbers; the three other aoe_target bosses this toolkit change touches have none of the
     * new keys (BossToolkitKeysTest checks every spec for them).
     */
    @Test
    fun `his spec has the wiki numbers and the crazy archaeologist, chaos fanatic and vetion none of the new keys`() {
        val spec = BossSpecLoader.load(DERANGED_KEY)
        check(BossAttackRules.problems(spec).isEmpty()) { "${BossAttackRules.problems(spec)}" }
        val p = spec.specials.single { it.name == "learn_to_read" }.params
        check(AoeTarget.range(p["damage"]) == 0..56) { "damage ${p["damage"]}" }
        check(spec.npc.respawnTicks == RESPAWN_TICKS) { "respawn_ticks ${spec.npc.respawnTicks}" }
        check(spec.attacks.single { it.special == "learn_to_read" }.cooldownAttacks == COOLDOWN_ATTACKS) { "cooldown_attacks" }
        check(AoeTarget.range(p["edge_damage"]) == 0..18) { "edge_damage ${p["edge_damage"]}" }
        check((p["land_ticks"] as Number).toInt() == LAND_TICKS) { "land_ticks ${p["land_ticks"]}" }
        check(AoeTarget.split(p) == (2 to SPLIT_TICKS)) { "split ${p["split"]}" }
        check(p["distinct"] == true && p["lands_after_death"] == true) { "$p" }
        for (key in listOf("crazy_archaeologist", "chaos_fanatic", "vetion")) {
            val other = BossSpecLoader.load(key)
            val aoe = other.specials.flatMap { it.effects }.filter { it.effect == "aoe_target" }
            check(aoe.isNotEmpty()) { "$key has no aoe_target to keep unchanged" }
            check(aoe.none { e -> e.params.keys.any { it in AoeTarget.KEYS } }) { "$key uses a new aoe_target key: $aoe" }
        }
    }

    @Test
    fun `aoe_target keys that could never work are refused`() {
        val text = specText()
        fun problems(t: String): String = BossAttackRules.problems(BossSpecLoader.parseText(DERANGED_KEY, t)).joinToString("; ")
        check(problems(text).isEmpty()) { "the good spec: ${problems(text)}" }
        val bad =
            listOf(
                "distinct is true or false" to text.replace("distinct = true", "distinct = 1"),
                "distinct: count 30 is more than the tiles within spread 2" to text.replace("count = 3\n", "count = 30\n"),
                "edge_damage is [lo, hi]" to text.replace("edge_damage = [0, 18]", "edge_damage = [18, 0]"),
                "edge_damage can't go with damage_percent" to text.replace("damage = [0, 56]", "damage = [0, 56]\ndamage_percent = [0, 50]"),
                "edge_damage needs a radius from 1" to text.replace("radius = 1\n", "radius = 0\n"),
                "split is { count, land_ticks }, each from 1" to text.replace("split = { count = 2, land_ticks = 4 }", "split = { count = 0, land_ticks = 4 }"),
                "split is { count, land_ticks }, each from 1" to text.replace("split = { count = 2, land_ticks = 4 }", "split = { count = 2 }"),
                "split is { count, land_ticks }, each from 1" to text.replace("split = { count = 2, land_ticks = 4 }", "split = 2"),
                "lands_after_death is true or false" to text.replace("lands_after_death = true", "lands_after_death = \"yes\""),
            )
        for ((expected, t) in bad) {
            check(t != text) { "the case for '$expected' changed nothing in the spec" }
            check(expected in problems(t)) { "$expected: ${problems(t)}" }
        }
    }

    private fun specText(): String {
        val root = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .firstOrNull { File(it, SPEC_FILE).isFile } ?: error("no $SPEC_FILE above ${System.getProperty("user.dir")}")
        return File(root, SPEC_FILE).readText().replace("\r\n", "\n")
    }

    private inline fun forced(block: () -> Unit) {
        BossSpecEngine.fired.clear()
        BossSpecEngine.forceSpecial = "learn_to_read"
        try {
            block()
        } finally {
            BossSpecEngine.forceSpecial = null
        }
    }

    private fun GameTestScope.setUp(name: String): Npc {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == name }
        val boss = spawnNpc(player.coords.translate(-type.size - GAP, 0), type)
        boss.infoProtocol = ObservedNpcInfo
        BossArenas.adopt(boss)
        return boss
    }

    /** A new archaeologist beside the player, Protect from Missiles on, "Learn to Read!" forced: him and the three books' tiles. */
    private fun GameTestScope.fireOnce(deps: Deps): Pair<Npc, List<CoordGrid>> {
        val boss = setUp(DERANGED)
        VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
        BossSpecEngine.aoeThrows.clear()
        forced {
            boss.opPlayer2(player, deps.ai)
            advanceUntil({ FIRED in BossSpecEngine.fired && BossSpecEngine.aoeThrows.isNotEmpty() }, timeoutTicks = FIGHT_TICKS) {
                "never threw; ${state(boss)}"
            }
        }
        return boss to BossSpecEngine.aoeThrows.first()
    }

    /** Ends a try: he dies, the player is far off while what is left lands, then back to full health. */
    private fun GameTestScope.finish(boss: Npc) {
        boss.hitpoints = 0
        player.placeAt(SPOT.translate(0, DODGE * 2))
        advance(ticks = LAND_TICKS + SPLIT_TICKS + 2)
        // Out of the world, so the next try's archaeologist is the only one (the death script may have taken him already).
        runCatching { npcRepo.del(boss, Int.MAX_VALUE) }
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
    }

    /** A tile beside two or more of [books] and on none of them, if there is one. */
    private fun besideTwo(books: List<CoordGrid>): CoordGrid? {
        val around = books.flatMap { b -> (-1..1).flatMap { dx -> (-1..1).map { dz -> b.translate(dx, dz) } } }.toSet() - books.toSet()
        return around.firstOrNull { t -> books.count { it.chebyshevDistance(t) == 1 } >= 2 }
    }

    /** Typeless hits an npc queued at a player (his books' hits), recorded while [during]'s block runs. */
    private class TypelessHits(private val of: Player) : CombatListener {
        val damage = ArrayList<Int>()

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            if (target === of && hit.isFromNpc && hit.type == HitType.Typeless) damage += hit.damage
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) = Unit

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) = Unit

        override fun attackDelay(player: Player, cycles: Int) = Unit

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) = Unit

        companion object {
            fun during(of: Player, block: () -> Unit): List<Int> {
                val hits = TypelessHits(of)
                val previous = CombatHooks.listener
                CombatHooks.listener = hits
                try {
                    block()
                } finally {
                    CombatHooks.listener = previous
                }
                return hits.damage
            }
        }
    }

    private fun assertTrue(ok: Boolean, message: () -> String) = check(ok, message)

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
        const val DERANGED = "fossil_crazy_archaeologist"
        const val DERANGED_KEY = "deranged_archaeologist"
        const val CRAZY = "crazy_archaeologist"
        const val FIRED = "deranged_archaeologist:learn_to_read"
        const val CRAZY_RAIN = "crazy_archaeologist:rain_of_knowledge"
        const val SPEC_FILE = "content/bosses/specs/deranged_archaeologist.toml"
        val SPOT = CoordGrid(6400, 6400)
        const val PLAYER_HP = 99
        const val GAP = 3
        const val FIGHT_TICKS = 40
        /** Wiki: four ticks after he speaks; the burst's delay is Authored (no Wiki number). */
        const val LAND_TICKS = 4
        const val SPLIT_TICKS = 4
        const val SPREAD = 2
        /** Spread 2 + radius 1 is 3 tiles; the burst's books are within that of the player's tile too. */
        const val DODGE = 8
        /** Wiki: "a maximum of 92 initial damage". */
        const val MAX_TOTAL = 92
        /** Wiki: respawn 50; a 25-tick cooldown, 8 of his 3-tick attacks. */
        const val RESPAWN_TICKS = 50
        const val COOLDOWN_ATTACKS = 8
        /** Throws tried before a test gives up on a roll above 0 (each edge roll is 0 one time in 19). */
        const val ATTEMPTS = 12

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
