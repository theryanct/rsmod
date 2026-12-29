package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.freeze.isFrozen
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.spec.SpecCoord
import org.rsmod.content.bosses.spec.SpecEffect
import org.rsmod.content.bosses.spec.SpecWay
import org.rsmod.content.bosses.toolkit.AoeTarget
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossAttackRules
import org.rsmod.content.bosses.toolkit.BossMeleeTypes
import org.rsmod.content.bosses.toolkit.BossMovesScript
import org.rsmod.content.bosses.toolkit.BossSpecAttacks
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossTravel
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.spot.EntitySpotanim
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * The spec keys added for Duke Sucellus, on made-up specs (no boss of [org.rsmod.content.bosses.spec.BossSpecFiles]
 * uses them yet): `after_style`, a hit's `unless_hidden` and `hidden_message`, scatter_strikes' `style` and
 * `prayer_blocks`, lasting_pool's `at_nearest` / `nearest` / `spread` / `spotanim` / `end_spotanim` / `prayer_drain` /
 * `below_hp_percent`. Each: what it does, what happens without it (the old way), and what is refused. The rest
 * (between_attacks' `group` .. `not_after`, a phase's `speed`) are in BossBetweenAttacksTest and BossPhasesTest.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BossToolkitKeysTest {
    class Deps @Inject constructor(val attacks: BossSpecAttacks, val moves: BossMovesScript)

    /**
     * Only the bosses in [KEY_USERS] use the new keys: Duke Sucellus, Araxxor (after_style), Zulrah, Robert the Strong
     * (unless_hidden, prayers_off, min_hit), the rune dragon, and three God Wars generals' min_hit (Wiki, Mod Ash: Graardor's
     * ranged "rolling 15-35 inclusive"; "Zilyana has a 10-20 attack and K'ril has a 10-30 attack"; K'ril's smash "35-49
     * inclusive"). Every other boss takes the old way (the tests below show the old way is kept).
     */
    @Test
    fun `only the listed bosses use the new keys`() {
        val users = (BossSpecLoader.loadAll() + BossSpecLoader.loadQuestBosses()).filter { usesNewKeys(it) }.map { it.key }.toSet()
        check(users == KEY_USERS) { "bosses using the new keys: $users, listed: $KEY_USERS" }
        // The check itself sees each key.
        for ((key, text) in listOf("after_style" to AFTER_STYLE, "unless_hidden" to HIDDEN, "prayers_off" to PRAYERS_OFF, "scatter style" to SCATTER, "lasting_pool" to POOL)) {
            check(usesNewKeys(BossSpecLoader.parseText("keys", text))) { "the usage check misses $key" }
        }
    }

    /**
     * aoe_target's opt-in keys (AoeTarget: distinct, edge_damage, split, lands_after_death): only the Deranged
     * archaeologist uses them, so every other aoe_target boss (Crazy archaeologist, Chaos Fanatic, Vet'ion, ..) keeps
     * the old way. What each does is in DerangedArchaeologistFightTest. Only aoe_target effects count: another effect may
     * share a key's name (scatter_strikes' lands_after_death, Zulrah's tail: its own key, BossMoves).
     */
    @Test
    fun `only the deranged archaeologist and the adamant dragon use aoe_target's opt-in keys`() {
        val users =
            (BossSpecLoader.loadAll() + BossSpecLoader.loadQuestBosses())
                .filter { s -> s.specials.any { sp -> sp.effects.any { e -> e.effect == "aoe_target" && e.params.keys.any { it in AoeTarget.KEYS } } } }
                .map { it.key }
        check(users == listOf("deranged_archaeologist", "ds2_adamant_dragon")) { "bosses with aoe_target's opt-in keys: $users" }
    }

    /** after_style melee: only after a melee attack (here his as_attack icicles); without the key after any attack. */
    @Test
    fun GameTestState.`after_style follows only his attacks of that style, and without it every attack`() =
        runInjectedGameTest(Deps::class, Module) { deps ->
            val boss = spawnBoss(OPEN_BOSS)
            player.placeAt(OPEN)
            val spec = BossSpecLoader.parseText("after", AFTER_STYLE)
            check(BossAttackRules.problems(spec).isEmpty()) { "the good spec: ${BossAttackRules.problems(spec)}" }
            deps.attacks.registerEffects(spec)
            fun slamAfter(type: HitType?): Boolean {
                BossSpecEngine.fired.clear()
                deps.attacks.attackEffect(boss, player, damage = 5, accurate = true, type = type)
                return "after:slam" in BossSpecEngine.fired
            }
            check(slamAfter(HitType.Melee)) { "no slam after a melee attack" }
            check(!slamAfter(HitType.Magic)) { "a slam after a magic attack" }
            check(!slamAfter(HitType.Ranged)) { "a slam after a ranged attack" }
            check(!slamAfter(null)) { "a slam after an attack of no known style" }
            // Without the key: the old way, after every attack.
            deps.attacks.registerEffects(BossSpecLoader.parseText("after", AFTER_STYLE.replace(", after_style = \"melee\"", "")))
            check(slamAfter(HitType.Magic) && slamAfter(HitType.Melee) && slamAfter(null)) { "without after_style a slam didn't follow every attack" }
        }

    /**
     * after_style that could never work is refused: without on_attack_percent, a style that isn't one, a style he has
     * no attack of. A special's as_attack hits count as his attack of their style (the icicles).
     */
    @Test
    fun `after_style that could never work is refused`() {
        fun problems(text: String): String = BossAttackRules.problems(BossSpecLoader.parseText("after", text)).joinToString("; ")
        check(problems(AFTER_STYLE).isEmpty()) { "the good spec: ${problems(AFTER_STYLE)}" }
        val bad =
            listOf(
                "trigger after_style needs on_attack_percent" to AFTER_STYLE.replace("on_attack_percent = 100, ", ""),
                "after_style is melee, ranged or magic" to AFTER_STYLE.replace("after_style = \"melee\"", "after_style = \"crush\""),
                "after_style ranged, but he has no ranged attack" to AFTER_STYLE.replace("after_style = \"melee\"", "after_style = \"ranged\""),
                "after_style melee, but he has no melee attack" to AFTER_STYLE.replace("as_attack = true", "as_attack = false"),
                // pierce (the special's own effect, Verac's) changes the hit of every style, so it can't wait for one.
                "after_style can't go with pierce: it changes the hit of every style" to
                    AFTER_STYLE.replace("[[specials.effects]]\neffect = \"prayers_off\"\n", "effect = \"pierce\"\n"),
                // A quest_boss's plain attacks reach the effects without their style: it would never fire there. The
                // listed-boss keys come out, or the loader refuses the spec before the rules see it.
                "trigger [after_style] needs the boss engine, which doesn't run a quest_boss" to
                    AFTER_STYLE.replace("display = \"After\"\n", "display = \"After\"\nquest_boss = true\n")
                        .replace("index = 97\n", "").replace("kc_key = \"keys\"\n", "").replace("hooks = [\"spec_attacks\"]\n", ""),
            )
        for ((expected, text) in bad) check(expected in problems(text)) { "$expected: ${problems(text)}" }
    }

    /**
     * unless_hidden: thrown with the player in his sight, it lands as nothing behind a pillar (a 3x1 pillar loc between
     * them on the test map), with hidden_message; in the open it hits. Without the key it hits behind the pillar too.
     */
    @Test
    fun GameTestState.`an unless_hidden hit misses behind a pillar, hits in the open, and without the key always hits`() =
        runInjectedGameTest(Deps::class, Module, PlayerHitScript::class) { deps ->
            val boss = spawnBoss(SPAWN)
            val pillar = findLocTypes { it.internalName == PILLAR_LOC }.first()
            placeMapLoc(PILLAR, pillar, LocShape.CentrepieceStraight, LocAngle.West)
            val spec = BossSpecLoader.parseText("hidden", HIDDEN)
            check(BossAttackRules.problems(spec).isEmpty()) { "the good spec: ${BossAttackRules.problems(spec)}" }
            check(BossAttackRules.hits(spec.attacks.single { it.special == "gaze" }, spec.specials.single().effects.single().params).single().unlessHidden) {
                "unless_hidden not read"
            }
            // Messages are read every tick: advance() clears the capture client before each tick (focused 51289324557
            // read them only after the last tick and found none).
            val behind = gaze(deps, boss, spec, at = BEHIND)
            check(behind.lost == 0) { "lost ${behind.lost} behind the pillar at $BEHIND" }
            check(HIDDEN_MESSAGE in behind.heard) { "no '$HIDDEN_MESSAGE' behind the pillar: ${behind.heard}" }
            val open = gaze(deps, boss, spec, at = VISIBLE)
            check(open.lost == GAZE_HIT) { "lost ${open.lost} in the open at $VISIBLE, not $GAZE_HIT" }
            check(HIDDEN_MESSAGE !in open.heard) { "'$HIDDEN_MESSAGE' in the open: ${open.heard}" }
            // Without the key: the old way, it lands behind the pillar too, with no message.
            val plain = BossSpecLoader.parseText("hidden", HIDDEN.replace(", unless_hidden = true, hidden_message = \"$HIDDEN_MESSAGE\"", ""))
            val always = gaze(deps, boss, plain, at = BEHIND)
            check(always.lost == GAZE_HIT) { "without unless_hidden lost ${always.lost} behind the pillar, not $GAZE_HIT" }
            check(HIDDEN_MESSAGE !in always.heard) { "'$HIDDEN_MESSAGE' without unless_hidden: ${always.heard}" }
        }

    /**
     * prayers_off (Robert the Strong's Strong Arrow, "deactivate any current prayer(s) if it hits"): a hit that gets to
     * the player in the open turns their prayer off; behind the pillar it stays on; without the key it stays on too.
     */
    @Test
    fun GameTestState.`a prayers_off hit turns prayers off only as it lands, and without the key never`() =
        runInjectedGameTest(Deps::class, Module, PlayerHitScript::class) { deps ->
            val boss = spawnBoss(SPAWN)
            val pillar = findLocTypes { it.internalName == PILLAR_LOC }.first()
            placeMapLoc(PILLAR, pillar, LocShape.CentrepieceStraight, LocAngle.West)
            val spec = BossSpecLoader.parseText("hidden", PRAYERS_OFF)
            check(BossAttackRules.problems(spec).isEmpty()) { "the good spec: ${BossAttackRules.problems(spec)}" }
            val open = gaze(deps, boss, spec, at = VISIBLE, praying = true)
            check(open.lost == GAZE_HIT && !open.prayerOn) { "in the open: lost ${open.lost}, prayer still on ${open.prayerOn}" }
            val behind = gaze(deps, boss, spec, at = BEHIND, praying = true)
            check(behind.lost == 0 && behind.prayerOn) { "behind the pillar: lost ${behind.lost}, prayer on ${behind.prayerOn}" }
            val plain = gaze(deps, boss, BossSpecLoader.parseText("hidden", HIDDEN), at = VISIBLE, praying = true)
            check(plain.lost == GAZE_HIT && plain.prayerOn) { "without prayers_off: lost ${plain.lost}, prayer on ${plain.prayerOn}" }
        }

    @Test
    fun `prayers_off that could never work is refused`() {
        fun problems(text: String): String = BossAttackRules.problems(BossSpecLoader.parseText("hidden", text)).joinToString("; ")
        check(problems(PRAYERS_OFF).isEmpty()) { "the good spec: ${problems(PRAYERS_OFF)}" }
        val bad =
            listOf(
                "a hit's prayers_off is true or false" to PRAYERS_OFF.replace("prayers_off = true", "prayers_off = \"yes\""),
                "prayers_off needs unless_hidden" to PRAYERS_OFF.replace("unless_hidden = true, hidden_message = \"$HIDDEN_MESSAGE\", ", ""),
            )
        for ((expected, text) in bad) check(expected in problems(text)) { "$expected: ${problems(text)}" }
    }

    /**
     * min_hit (Robert the Strong's Strong Arrow, Wiki "50+", the quick guide "up to 60"): every hit that gets through rolls
     * from it up to its max; without the key from 0 (the old way), so over 30 throws some fall below it.
     */
    @Test
    fun GameTestState.`a min_hit hit rolls from it up to its max, without the key from 0`() =
        runInjectedGameTest(Deps::class, Module, PlayerHitScript::class) { deps ->
            val boss = spawnBoss(SPAWN)
            val spec = BossSpecLoader.parseText("hidden", MIN_HIT)
            check(BossAttackRules.problems(spec).isEmpty()) { "the good spec: ${BossAttackRules.problems(spec)}" }
            val rolled = (1..THROWS).map { gaze(deps, boss, spec, at = VISIBLE).lost }
            check(rolled.all { it in MIN_GAZE..GAZE_HIT }) { "with min_hit $MIN_GAZE: $rolled" }
            val plain = BossSpecLoader.parseText("hidden", MIN_HIT.replace("min_hit = $MIN_GAZE, ", ""))
            val old = (1..THROWS).map { gaze(deps, boss, plain, at = VISIBLE).lost }
            check(old.all { it in 0..GAZE_HIT } && old.any { it < MIN_GAZE }) { "without min_hit: $old" }
        }

    @Test
    fun `min_hit that could never work is refused`() {
        fun problems(text: String): String = BossAttackRules.problems(BossSpecLoader.parseText("hidden", text)).joinToString("; ")
        check(problems(MIN_HIT).isEmpty()) { "the good spec: ${problems(MIN_HIT)}" }
        val range = "a hit's min_hit is a number from 1 up to its max_hit"
        val bad =
            listOf(
                range to MIN_HIT.replace("min_hit = $MIN_GAZE", "min_hit = 0"),
                range to MIN_HIT.replace("min_hit = $MIN_GAZE", "min_hit = ${GAZE_HIT + 1}"),
                range to MIN_HIT.replace("min_hit = $MIN_GAZE", "min_hit = \"high\""),
                "min_hit can't go with always_max" to MIN_HIT.replace("min_hit = $MIN_GAZE, ", "min_hit = $MIN_GAZE, always_max = true, "),
            )
        for ((expected, text) in bad) check(expected in problems(text)) { "$expected: ${problems(text)}" }
    }

    /**
     * impact_height (TzTok-Jad's boulder): a special's hits without a projectile draw the attack's impact at that height;
     * without the key on the ground (0), as Kolodion's god spells keep.
     */
    @Test
    fun GameTestState.`an impact_height hit draws its impact at that height, without the key on the ground`() =
        runInjectedGameTest(Deps::class, Module, PlayerHitScript::class) { deps ->
            val boss = spawnBoss(SPAWN)
            player.placeAt(VISIBLE)
            setUpPlayer()
            fun drawnAt(text: String): Int {
                val spec = BossSpecLoader.parseText("impact", text)
                check(BossAttackRules.problems(spec).isEmpty()) { "the good spec: ${BossAttackRules.problems(spec)}" }
                val before = player.pendingSpotanims.size
                deps.attacks.runHits(boss, player, spec.attacks.single { it.special == "rock" }, spec.specials.single { it.name == "rock" })
                check(player.pendingSpotanims.size == before + 1) { "no impact drawn: ${player.pendingSpotanims.size - before}" }
                return EntitySpotanim(player.pendingSpotanims.getLong(player.pendingSpotanims.size - 1)).height
            }
            check(drawnAt(IMPACT) == IMPACT_AT) { "with impact_height $IMPACT_AT: ${drawnAt(IMPACT)}" }
            val plain = IMPACT.replace("impact_height = $IMPACT_AT\n", "")
            check(drawnAt(plain) == 0) { "without impact_height: ${drawnAt(plain)}" }
        }

    @Test
    fun `only tztok-jad uses impact_height, at 124`() {
        val users =
            (BossSpecLoader.loadAll() + BossSpecLoader.loadQuestBosses())
                .flatMap { s -> s.attacks.filter { it.impactHeight != null }.map { "${s.key} ${it.name} ${it.impactHeight}" } }
        check(users == listOf("tztok_jad ranged $IMPACT_AT")) { "attacks with impact_height: $users" }
    }

    @Test
    fun `impact_height that could never work is refused`() {
        fun problems(text: String): String = BossAttackRules.problems(BossSpecLoader.parseText("impact", text)).joinToString("; ")
        check(problems(IMPACT).isEmpty()) { "the good spec: ${problems(IMPACT)}" }
        val bad =
            listOf(
                "impact_height is a number from 0" to IMPACT.replace("impact_height = $IMPACT_AT", "impact_height = -1"),
                "impact_height is for an attack without a projectile" to
                    IMPACT.replace("impact_height = $IMPACT_AT\n", "impact_height = $IMPACT_AT\nprojectile = \"tzhaar_fire_spit_travel\"\n"),
                "impact_height needs an impact_spotanim or miss_spotanim" to IMPACT.replace("impact_spotanim = \"$ROCK\"\n", ""),
                "impact_height is for a special's hits" to IMPACT.replace("special = \"rock\"\n", ""),
            )
        for ((expected, text) in bad) check(expected in problems(text)) { "$expected: ${problems(text)}" }
        val word = runCatching { BossSpecLoader.parseText("impact", IMPACT.replace("impact_height = $IMPACT_AT", "impact_height = \"high\"")) }
        check(word.exceptionOrNull()?.message?.contains("impact_height is a number") == true) { "impact_height \"high\": $word" }
    }

    /**
     * cooldown_first (Robert the Strong: his Strong Arrow never as his first attack; his fight's test shows it at work):
     * one that isn't true or false fails the spec's load, and one without its attack's special and cooldown_attacks,
     * which would do nothing, is refused.
     */
    @Test
    fun `cooldown_first that could never work is refused`() {
        val good = "[[attacks]]\nname = \"gaze_attack\"\nstyle = \"magic\"\nmax_hit = 0\nrange = 20\nspeed = 6\nspecial = \"gaze\"\n"
        check(good in HIDDEN) { "HIDDEN's gaze attack changed" }
        val first = HIDDEN.replace(good, good + "cooldown_attacks = 3\ncooldown_first = true\n")
        fun problems(text: String): String = BossAttackRules.problems(BossSpecLoader.parseText("hidden", text)).joinToString("; ")
        check(problems(first).isEmpty()) { "the good spec: ${problems(first)}" }
        check(BossSpecLoader.parseText("hidden", first).attacks.single { it.special == "gaze" }.cooldownFirst) { "cooldown_first not read" }
        val word = runCatching { BossSpecLoader.parseText("hidden", first.replace("cooldown_first = true", "cooldown_first = \"yes\"")) }
        check(word.exceptionOrNull()?.message?.contains("cooldown_first is true or false") == true) { "cooldown_first \"yes\": $word" }
        val needs = "cooldown_first needs a special and cooldown_attacks"
        check(needs in problems(first.replace("cooldown_attacks = 3\n", ""))) { "without cooldown_attacks: ${problems(first.replace("cooldown_attacks = 3\n", ""))}" }
        val noSpecial = HEAD.replace("speed = 5\n", "speed = 5\ncooldown_attacks = 3\ncooldown_first = true\n")
        check(needs in problems("key = \"plain\"\ndisplay = \"Plain\"\n$noSpecial")) { "without a special: ${problems("key = \"plain\"\ndisplay = \"Plain\"\n$noSpecial")}" }
    }

    @Test
    fun `unless_hidden and hidden_message that could never work are refused`() {
        fun problems(text: String): String = BossAttackRules.problems(BossSpecLoader.parseText("hidden", text)).joinToString("; ")
        check(problems(HIDDEN).isEmpty()) { "the good spec: ${problems(HIDDEN)}" }
        val bad =
            listOf(
                "needs a delay from 2" to HIDDEN.replace("delay = 4", "delay = 1"),
                "unless_hidden is true or false" to HIDDEN.replace("unless_hidden = true", "unless_hidden = \"yes\""),
                "one landing rule" to HIDDEN.replace("unless_hidden = true", "unless_hidden = true, prayer_at_landing = true"),
                "hidden_message needs unless_hidden" to HIDDEN.replace("unless_hidden = true, ", ""),
                "hidden_message is a line" to HIDDEN.replace("hidden_message = \"$HIDDEN_MESSAGE\"", "hidden_message = 3"),
                // as_attack hits count as his attack as they are thrown; a hidden one may never land.
                "an unless_hidden hit can't be as_attack: it doesn't count as his attack" to HIDDEN.replace("params = { hits = ", "params = { as_attack = true, hits = "),
            )
        for ((expected, text) in bad) check(expected in problems(text)) { "$expected: ${problems(text)}" }
    }

    /**
     * group, by_hp, not_after and first_after are between_attacks' keys: on any other trigger they loaded and did nothing,
     * so they are refused there. first_after stays allowed with after_attacks or cycle, whose own key it also is (bull.toml).
     */
    @Test
    fun `between_attacks keys without between_attacks are refused`() {
        fun problems(text: String): String = BossAttackRules.problems(BossSpecLoader.parseText("scatter", text)).joinToString("; ")
        val plain = "trigger = { on_attack_percent = 100 }"
        check(plain in SCATTER) { "SCATTER's trigger changed" }
        check("needs between_attacks" !in problems(SCATTER)) { "the plain spec: ${problems(SCATTER)}" }
        for ((key, value) in listOf("group" to "\"a\"", "by_hp" to "[[50, 5]]", "not_after" to "[\"strike\"]", "first_after" to "3")) {
            val text = SCATTER.replace(plain, "trigger = { on_attack_percent = 100, $key = $value }")
            check("trigger [$key] needs between_attacks" in problems(text)) { "$key without between_attacks: ${problems(text)}" }
        }
        // first_after with after_attacks or cycle: their own key, not refused.
        for (trigger in listOf("after_attacks = [1, 6], first_after = 3", "after_attacks = [1, 6], first_after = 3, cycle = \"alternate\"")) {
            val text = SCATTER.replace(plain, "trigger = { $trigger }")
            check("needs between_attacks" !in problems(text)) { "$trigger: ${problems(text)}" }
        }
        // No boss there is gets it.
        for (spec in BossSpecLoader.loadAll() + BossSpecLoader.loadQuestBosses()) {
            val found = BossAttackRules.problems(spec).filter { "needs between_attacks" in it }
            check(found.isEmpty()) { "${spec.key}: $found" }
        }
    }

    /**
     * scatter_strikes style melee with prayer_blocks 25: Protect from Melee takes a quarter off (40 -> 30); without the
     * keys the strike is typeless and the prayer takes nothing off (the old way).
     */
    @Test
    fun GameTestState.`a melee scatter strike meets protect from melee, without style it is typeless`() =
        runInjectedGameTest(Deps::class, Module, PlayerHitScript::class, PrayerTabScript::class) { deps ->
            val boss = spawnBoss(OPEN_BOSS)
            player.placeAt(OPEN)
            setUpPlayer()
            VarPlayerIntMapSetter.set(player, varbits.protect_from_melee, 1)
            val spec = BossSpecLoader.parseText("scatter", SCATTER)
            fun lost(params: Map<String, Any?>): Int {
                player.setCurrentLevel(stats.hitpoints, HELD_HP)
                player.setCurrentLevel(stats.prayer, 99)
                deps.moves.startMove(spec, boss, player, SpecEffect("scatter_strikes", params))
                advance(ticks = STRIKE_TICKS)
                return HELD_HP - player.hitpoints
            }
            val effect = spec.specials.single().effects.single()
            check(deps.moves.moveProblems(effect).isEmpty()) { "the good strike: ${deps.moves.moveProblems(effect)}" }
            val prayed = lost(effect.params)
            check(prayed == STRIKE_HIT * 3 / 4) { "a melee strike, a quarter blocked, through Protect from Melee: lost $prayed of $STRIKE_HIT, not ${STRIKE_HIT * 3 / 4}" }
            val typeless = lost(effect.params - "style" - "prayer_blocks")
            check(typeless == STRIKE_HIT) { "without style: lost $typeless through Protect from Melee, not $STRIKE_HIT" }
        }

    @Test
    fun GameTestState.`scatter_strikes style and prayer_blocks that could never work are refused`() =
        runInjectedGameTest(Deps::class, Module) { deps ->
            val good = BossSpecLoader.parseText("scatter", SCATTER).specials.single().effects.single().params
            fun problems(params: Map<String, Any?>): String = deps.moves.moveProblems(SpecEffect("scatter_strikes", params)).joinToString("; ")
            check(problems(good).isEmpty()) { "the good strike: ${problems(good)}" }
            val bad =
                listOf(
                    "style is melee, ranged or magic" to good + ("style" to "crush"),
                    "prayer_blocks needs a style" to good - "style",
                    "prayer_blocks is a share from 0 to 99" to good + ("prayer_blocks" to 100),
                    "prayer_blocks is a share from 0 to 99" to good + ("prayer_blocks" to "half"),
                )
            for ((expected, params) in bad) check(expected in problems(params)) { "$expected: ${problems(params)}" }
        }

    /**
     * lasting_pool at_nearest with nearest 2 and spread 1: the 3x3 round the listed tile second nearest the player,
     * draining prayer_drain each tick on it; below_hp_percent 50: nothing above half. Without the keys the old way: one
     * tile, the player's, no drain.
     */
    @Test
    fun GameTestState.`a lasting_pool forms on the nth nearest listed tile, drains prayer, only below its line`() =
        runInjectedGameTest(Deps::class, Module, PlayerHitScript::class, BossMovesScript::class) { deps ->
            val boss = spawnBoss(OPEN_BOSS)
            player.placeAt(OPEN)
            setUpPlayer()
            val spec = BossSpecLoader.parseText("pool", POOL)
            val effect = spec.specials.single().effects.single()
            check(deps.moves.moveProblems(effect).isEmpty()) { "the good pool: ${deps.moves.moveProblems(effect)}" }
            fun pool(params: Map<String, Any?>): Set<CoordGrid> {
                deps.moves.startMove(spec, boss, player, SpecEffect("lasting_pool", params))
                advance(ticks = POOL_FORMS)
                return deps.moves.poolTiles(boss)
            }
            // Above half: nothing.
            check(pool(effect.params).isEmpty()) { "a pool above half his hitpoints" }
            boss.hitpoints = boss.baseHitpointsLvl * 2 / 5
            val tiles = pool(effect.params)
            val square = buildSet { for (dx in -1..1) for (dz in -1..1) add(SECOND_NEAREST.translate(dx, dz)) }
            check(tiles == square) { "below half: pool on $tiles, not the 3x3 round $SECOND_NEAREST" }
            player.placeAt(SECOND_NEAREST)
            player.setCurrentLevel(stats.prayer, 99)
            advance(ticks = 2)
            check(player.prayerLvl < 99) { "no prayer drained on the pool" }
            check(player.hitpoints == HELD_HP) { "damage [0, 0] hurt: ${player.hitpoints}" }
        }

    /** Without the new keys a lasting_pool is the old one: on the player's tile, with a loc, no prayer drain. */
    @Test
    fun GameTestState.`a lasting_pool without the new keys forms on the player's tile and drains nothing`() =
        runInjectedGameTest(Deps::class, Module, PlayerHitScript::class, BossMovesScript::class) { deps ->
            val boss = spawnBoss(OPEN_BOSS)
            player.placeAt(OPEN)
            setUpPlayer()
            val spec = BossSpecLoader.parseText("pool", POOL)
            val old = mapOf<String, Any?>("loc" to OLD_POOL_LOC, "delay_ticks" to 1, "ticks" to 10, "damage" to listOf(0, 0))
            check(deps.moves.moveProblems(SpecEffect("lasting_pool", old)).isEmpty()) { "the old pool: ${deps.moves.moveProblems(SpecEffect("lasting_pool", old))}" }
            deps.moves.startMove(spec, boss, player, SpecEffect("lasting_pool", old))
            advance(ticks = POOL_FORMS)
            check(deps.moves.poolTiles(boss) == setOf(OPEN)) { "the old pool on ${deps.moves.poolTiles(boss)}, not the player's $OPEN" }
            player.setCurrentLevel(stats.prayer, 99)
            advance(ticks = 2)
            check(player.prayerLvl == 99) { "the old pool drained prayer" }
        }

    /** lasting_pool's keys that could never work are refused. */
    @Test
    fun GameTestState.`lasting_pool keys that could never work are refused`() =
        runInjectedGameTest(Deps::class, Module) { deps ->
            val good = BossSpecLoader.parseText("pool", POOL).specials.single().effects.single().params
            fun problems(params: Map<String, Any?>): String = deps.moves.moveProblems(SpecEffect("lasting_pool", params)).joinToString("; ")
            check(problems(good).isEmpty()) { "the good pool: ${problems(good)}" }
            val bad =
                listOf(
                    "a loc or a spotanim, not both" to good + ("loc" to OLD_POOL_LOC),
                    "end_spotanim needs its spotanim" to good - "spotanim",
                    "nearest is from 1 to the tiles" to good + ("nearest" to 3),
                    "nearest needs at_nearest" to good - "at_nearest" - "spread",
                    "spread needs at_nearest" to good - "at_nearest" - "nearest",
                    "prayer_drain is a number from 1" to good + ("prayer_drain" to 0),
                    "below_hp_percent is from 1 to 99" to good + ("below_hp_percent" to 100),
                    "at_nearest is [[x, z], ..]" to good + ("at_nearest" to listOf(OPEN.x, OPEN.z)),
                    "unknown spotanim" to good + ("end_spotanim" to "no_such_spotanim"),
                )
            for ((expected, params) in bad) check(expected in problems(params)) { "$expected: ${problems(params)}" }
        }

    /**
     * scatter_strikes stun_ticks (Zulrah's tail): whoever it strikes is stunned too, held for those ticks; without the key
     * the strike only hits (the old way).
     */
    @Test
    fun GameTestState.`a scatter strike with stun_ticks stuns whoever it strikes, without the key it only hits`() =
        runInjectedGameTest(Deps::class, Module, PlayerHitScript::class) { deps ->
            val boss = spawnBoss(OPEN_BOSS)
            player.placeAt(OPEN)
            setUpPlayer()
            val spec = BossSpecLoader.parseText("scatter", SCATTER)
            val plain = spec.specials.single().effects.single().params - "style" - "prayer_blocks"
            fun strike(params: Map<String, Any?>): Pair<Int, Boolean> {
                player.setCurrentLevel(stats.hitpoints, HELD_HP)
                val before = BossSpecEngine.strikeStuns
                deps.moves.startMove(spec, boss, player, SpecEffect("scatter_strikes", params))
                advance(ticks = STRIKE_TICKS)
                check(player.hitpoints < HELD_HP) { "the strike missed the player on its tile" }
                return (BossSpecEngine.strikeStuns - before) to player.isFrozen()
            }
            val stunning = plain + ("stun_ticks" to STUN_TICKS)
            check(deps.moves.moveProblems(SpecEffect("scatter_strikes", stunning)).isEmpty()) {
                "the good strike: ${deps.moves.moveProblems(SpecEffect("scatter_strikes", stunning))}"
            }
            val (stuns, held) = strike(stunning)
            check(stuns == 1 && held) { "with stun_ticks: $stuns stuns, held=$held" }
            advance(ticks = STUN_TICKS + 1)
            check(!player.isFrozen()) { "still held after its $STUN_TICKS ticks" }
            val (none, heldWithout) = strike(plain)
            check(none == 0 && !heldWithout) { "without stun_ticks: $none stuns, held=$heldWithout" }
        }

    @Test
    fun GameTestState.`scatter_strikes stun_ticks that could never work is refused`() =
        runInjectedGameTest(Deps::class, Module) { deps ->
            val good = BossSpecLoader.parseText("scatter", SCATTER).specials.single().effects.single().params + ("stun_ticks" to STUN_TICKS)
            fun problems(params: Map<String, Any?>): String = deps.moves.moveProblems(SpecEffect("scatter_strikes", params)).joinToString("; ")
            check(problems(good).isEmpty()) { "the good strike: ${problems(good)}" }
            // The boot's own rules too: an effect param they don't know fails every spec boot.
            val spec = BossSpecLoader.parseText("scatter", SCATTER.replace("prayer_blocks = 25 }", "prayer_blocks = 25, stun_ticks = $STUN_TICKS }"))
            check(spec.specials.single().effects.single().params["stun_ticks"].let { it as? Number }?.toInt() == STUN_TICKS) { "the spec has no stun_ticks" }
            check(BossAttackRules.problems(spec).isEmpty()) { "the good spec: ${BossAttackRules.problems(spec)}" }
            for (bad in listOf<Any>(0, -2, "long")) {
                val found = problems(good + ("stun_ticks" to bad))
                check("scatter_strikes' stun_ticks is a number of ticks from 1" in found) { "stun_ticks $bad: $found" }
            }
        }

    /**
     * scatter_strikes lands_after_death (Zulrah's tail): a strike thrown before he died still lands; without the key
     * nothing lands once he is dead (the old way).
     */
    @Test
    fun GameTestState.`a scatter strike with lands_after_death lands though he died, without the key it doesn't`() =
        runInjectedGameTest(Deps::class, Module, PlayerHitScript::class) { deps ->
            val boss = spawnBoss(OPEN_BOSS)
            player.placeAt(OPEN)
            setUpPlayer()
            val spec = BossSpecLoader.parseText("scatter", SCATTER)
            val plain = spec.specials.single().effects.single().params - "style" - "prayer_blocks"
            fun lostAfterDeath(params: Map<String, Any?>): Int {
                boss.hitpoints = boss.baseHitpointsLvl
                player.setCurrentLevel(stats.hitpoints, HELD_HP)
                deps.moves.startMove(spec, boss, player, SpecEffect("scatter_strikes", params))
                // He dies as it flies.
                boss.hitpoints = 0
                advance(ticks = STRIKE_TICKS)
                return HELD_HP - player.hitpoints
            }
            val after = plain + ("lands_after_death" to true)
            check(deps.moves.moveProblems(SpecEffect("scatter_strikes", after)).isEmpty()) {
                "the good strike: ${deps.moves.moveProblems(SpecEffect("scatter_strikes", after))}"
            }
            check(lostAfterDeath(after) > 0) { "with lands_after_death the strike thrown before his death didn't land" }
            check(lostAfterDeath(plain) == 0) { "without lands_after_death a strike landed though he was dead" }
        }

    @Test
    fun GameTestState.`scatter_strikes lands_after_death that could never work is refused`() =
        runInjectedGameTest(Deps::class, Module) { deps ->
            val good = BossSpecLoader.parseText("scatter", SCATTER).specials.single().effects.single().params + ("lands_after_death" to true)
            fun problems(params: Map<String, Any?>): String = deps.moves.moveProblems(SpecEffect("scatter_strikes", params)).joinToString("; ")
            check(problems(good).isEmpty()) { "the good strike: ${problems(good)}" }
            // The boot's own rules too: an effect param they don't know fails every spec boot.
            val spec = BossSpecLoader.parseText("scatter", SCATTER.replace("prayer_blocks = 25 }", "prayer_blocks = 25, lands_after_death = true }"))
            check(spec.specials.single().effects.single().params["lands_after_death"] == true) { "the spec has no lands_after_death" }
            check(BossAttackRules.problems(spec).isEmpty()) { "the good spec: ${BossAttackRules.problems(spec)}" }
            for (bad in listOf<Any>(1, "yes")) {
                val found = problems(good + ("lands_after_death" to bad))
                check("scatter_strikes' lands_after_death is true or false" in found) { "lands_after_death $bad: $found" }
            }
        }

    /**
     * lasting_pool loc_footprint (Zulrah's 3x3 venom cloud): one loc for the whole square, on its south-west tile, and
     * every tile of it still hurts; without the key a loc on each of its 9 tiles (the old way).
     */
    @Test
    fun GameTestState.`a lasting_pool with loc_footprint puts one loc on its south-west tile, without the key one on every tile`() =
        runInjectedGameTest(Deps::class, Module, PlayerHitScript::class, BossMovesScript::class) { deps ->
            val boss = spawnBoss(OPEN_BOSS)
            player.placeAt(OPEN)
            setUpPlayer()
            val spec = BossSpecLoader.parseText("pool", POOL)
            val square = buildSet { for (dx in -1..1) for (dz in -1..1) add(NEAREST.translate(dx, dz)) }
            val base =
                mapOf<String, Any?>(
                    "loc" to CLOUD_LOC, "delay_ticks" to 1, "ticks" to 10, "damage" to listOf(0, 0),
                    "at_nearest" to listOf(listOf(NEAREST.x, NEAREST.z)), "nearest" to 1, "spread" to 1,
                )
            fun locsOn(params: Map<String, Any?>): Set<CoordGrid> {
                check(deps.moves.moveProblems(SpecEffect("lasting_pool", params)).isEmpty()) {
                    "the pool: ${deps.moves.moveProblems(SpecEffect("lasting_pool", params))}"
                }
                deps.moves.startMove(spec, boss, player, SpecEffect("lasting_pool", params))
                advance(ticks = POOL_FORMS)
                check(deps.moves.poolTiles(boss) == square) { "pool on ${deps.moves.poolTiles(boss)}, not the 3x3 round $NEAREST" }
                return square.filter { t -> findLocs(t).any { it.coords == t } }.toSet()
            }
            val sw = NEAREST.translate(-1, -1)
            val one = locsOn(base + ("loc_footprint" to true))
            check(one == setOf(sw)) { "with loc_footprint locs on $one, not only its south-west tile $sw" }
            // Each of its tiles hurts: the pool, not its loc, is what is stood on.
            check(deps.moves.poolTiles(boss).containsAll(square)) { "a tile of the square isn't pool: ${deps.moves.poolTiles(boss)}" }
            advance(ticks = 12)
            val every = locsOn(base)
            check(every == square) { "without loc_footprint locs on $every, not all 9 tiles" }
        }

    @Test
    fun GameTestState.`lasting_pool loc_footprint that could never work is refused`() =
        runInjectedGameTest(Deps::class, Module) { deps ->
            val good =
                mapOf<String, Any?>(
                    "loc" to CLOUD_LOC, "delay_ticks" to 1, "ticks" to 10, "damage" to listOf(0, 0),
                    "at_nearest" to listOf(listOf(NEAREST.x, NEAREST.z)), "nearest" to 1, "spread" to 1, "loc_footprint" to true,
                )
            fun problems(params: Map<String, Any?>): String = deps.moves.moveProblems(SpecEffect("lasting_pool", params)).joinToString("; ")
            check(problems(good).isEmpty()) { "the good pool: ${problems(good)}" }
            // The boot's own rules too: an effect param they don't know fails every spec boot.
            val spec = BossSpecLoader.parseText("pool", POOL.replace("below_hp_percent = 50 }", "below_hp_percent = 50, loc_footprint = true }"))
            check(spec.specials.single().effects.single().params["loc_footprint"] == true) { "the spec has no loc_footprint" }
            check(BossAttackRules.problems(spec).isEmpty()) { "the good spec: ${BossAttackRules.problems(spec)}" }
            val bad =
                listOf(
                    "lasting_pool's loc_footprint is true or false" to good + ("loc_footprint" to "yes"),
                    "lasting_pool's loc_footprint needs a loc and a spread from 1" to good - "loc" + ("spotanim" to "spotanim_duke_vent_01_spawn_01"),
                    "lasting_pool's loc_footprint needs a loc and a spread from 1" to good + ("spread" to 0),
                )
            for ((expected, params) in bad) check(expected in problems(params)) { "$expected: ${problems(params)}" }
        }

    /**
     * [spec]'s gaze thrown with the player at [VISIBLE] (in his sight), who then stands on [at] until it lands: what
     * they lost and what they were told.
     */
    private fun GameTestScope.gaze(deps: Deps, boss: Npc, spec: BossSpec, at: CoordGrid, praying: Boolean = false): Gaze {
        player.placeAt(VISIBLE)
        setUpPlayer()
        if (praying) VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 1)
        val attack = spec.attacks.single { it.special == "gaze" }
        deps.attacks.runHits(boss, player, attack, spec.specials.single { it.name == "gaze" })
        player.placeAt(at)
        val heard = ArrayList<String>()
        repeat(GAZE_LANDS) {
            player.setCurrentLevel(stats.prayer, 99)
            advance(ticks = 1)
            heard += client.mapOf(MessageGame::message)
        }
        return Gaze(HELD_HP - player.hitpoints, heard, player.vars[varbits.protect_from_magic] == 1)
    }

    /**
     * sweeping_hazards' opt-in `min_hit` and `style = "typeless"` (Galvek's tsunami, Mod Ash: "70-120 inclusive"): a wave
     * through Protect from Melee rolls from min_hit to max_hit every time. Without `style` the old melee hit meets the
     * prayer (nothing lost); without `min_hit` the roll starts at 0 (some below it in [SWEEPS]).
     */
    @Test
    fun GameTestState.`a typeless sweep with min_hit rolls from it through prayer, without the keys the old way`() =
        runInjectedGameTest(Deps::class, Module, PlayerHitScript::class, PrayerTabScript::class, BossMovesScript::class) { deps ->
            val boss = spawnBoss(OPEN_BOSS)
            player.placeAt(OPEN)
            setUpPlayer()
            val spec = BossSpecLoader.parseText("wave", WAVE)
            val effect = spec.specials.single().effects.single()
            check(deps.moves.moveProblems(effect).isEmpty()) { "the good wave: ${deps.moves.moveProblems(effect)}" }
            fun lost(params: Map<String, Any?>): Int {
                player.setCurrentLevel(stats.hitpoints, HELD_HP)
                player.setCurrentLevel(stats.prayer, 99)
                VarPlayerIntMapSetter.set(player, varbits.protect_from_melee, 1)
                deps.moves.startMove(spec, boss, player, SpecEffect("sweeping_hazards", params))
                advance(ticks = SWEEP_TICKS)
                return HELD_HP - player.hitpoints
            }
            val waves = List(SWEEPS) { lost(effect.params) }
            check(waves.all { it in WAVE_MIN..WAVE_MAX }) { "typeless waves from $WAVE_MIN through Protect from Melee: $waves" }
            val melee = List(SWEEPS) { lost(effect.params - "style") }
            check(melee.all { it == 0 }) { "without style the melee hit meets Protect from Melee: $melee" }
            val fromZero = List(SWEEPS) { lost(effect.params - "min_hit") }
            check(fromZero.any { it < WAVE_MIN } && fromZero.all { it in 0..WAVE_MAX }) { "without min_hit the roll starts at 0: $fromZero" }
        }

    /**
     * sweeping_hazards' opt-in `hit_once = true` (Galvek's tsunami: one wave hits a player once, also when they step into
     * another column): two hazards of one sweep over the player strike once with it; without it, each strikes.
     */
    @Test
    fun GameTestState.`a sweep with hit_once strikes a player once, without it each hazard strikes`() =
        runInjectedGameTest(Deps::class, Module, PlayerHitScript::class, PrayerTabScript::class, BossMovesScript::class) { deps ->
            val boss = spawnBoss(OPEN_BOSS)
            player.placeAt(OPEN)
            setUpPlayer()
            check(TWO_WAVES != WAVE && "count_by_hp = [[0, 2]]" in TWO_WAVES) { "the two waves are not two: $TWO_WAVES" }
            val spec = BossSpecLoader.parseText("waves", TWO_WAVES)
            val effect = spec.specials.single().effects.single()
            check((effect.params["paths"] as List<*>).size == 2) { "two paths: ${effect.params["paths"]}" }
            check(deps.moves.moveProblems(effect).isEmpty()) { "the two waves: ${deps.moves.moveProblems(effect)}" }
            fun lost(params: Map<String, Any?>): Int {
                player.setCurrentLevel(stats.hitpoints, HELD_HP)
                deps.moves.startMove(spec, boss, player, SpecEffect("sweeping_hazards", params))
                // Each hazard that runs, seen on the map as it goes (distinct npcs of the hazard's type).
                val seen = HashSet<Npc>()
                repeat(SWEEP_TICKS) {
                    advance()
                    npcRepo.findAll(ZoneKey.from(OPEN), 2).filter { it.isSlotAssigned && it.type.internalName == "vardorvis_axe" }.forEach { seen += it }
                }
                check(seen.size == 2) { "hazards that ran: ${seen.size}, not 2" }
                return HELD_HP - player.hitpoints
            }
            val once = List(SWEEPS) { lost(effect.params + ("hit_once" to true)) }
            check(once.all { it in WAVE_MIN..WAVE_MAX }) { "with hit_once one strike a sweep: $once" }
            val each = List(SWEEPS) { lost(effect.params) }
            check(each.all { it in 2 * WAVE_MIN..2 * WAVE_MAX }) { "without hit_once each hazard strikes: $each" }
        }

    @Test
    fun GameTestState.`sweeping_hazards min_hit and style that could never work are refused`() =
        runInjectedGameTest(Deps::class, Module) { deps ->
            val good = BossSpecLoader.parseText("wave", WAVE).specials.single().effects.single().params
            fun problems(params: Map<String, Any?>): String = deps.moves.moveProblems(SpecEffect("sweeping_hazards", params)).joinToString("; ")
            check(problems(good).isEmpty()) { "the good wave: ${problems(good)}" }
            val bad =
                listOf(
                    "min_hit is a number from 1" to good + ("min_hit" to 0),
                    "min_hit is a number from 1" to good + ("min_hit" to "high"),
                    "min_hit needs a max_hit at least as high" to good + ("min_hit" to WAVE_MAX + 1),
                    "min_hit needs a max_hit at least as high" to good - "max_hit",
                    "style is \"typeless\" or left out" to good + ("style" to "melee"),
                    "prayer_blocks can't go with it" to good + ("prayer_blocks" to 50),
                    "hit_once is true or left out" to good + ("hit_once" to false),
                    "hit_once is true or left out" to good + ("hit_once" to "yes"),
                )
            for ((expected, params) in bad) check(expected in problems(params)) { "$expected: ${problems(params)}" }
            // The sweeps there are keep their old way: none of them uses the new keys, and none is refused.
            for (spec in BossSpecLoader.loadAll() + BossSpecLoader.loadQuestBosses()) {
                for (e in spec.specials.flatMap { it.effects }.filter { it.effect == "sweeping_hazards" }) {
                    if (spec.key != "galvek") check(listOf("min_hit", "style", "hit_once").none { it in e.params }) { "${spec.key} uses the new sweep keys" }
                    check(deps.moves.moveProblems(e).isEmpty()) { "${spec.key}: ${deps.moves.moveProblems(e)}" }
                }
            }
        }

    /** What a gaze cost the player, every game message they got while it flew, and whether their prayer is still on. */
    private class Gaze(val lost: Int, val heard: List<String>, val prayerOn: Boolean)

    private fun GameTestScope.setUpPlayer() {
        player.setBaseLevel(stats.hitpoints, 99)
        player.setCurrentLevel(stats.hitpoints, HELD_HP)
        player.setBaseLevel(stats.prayer, 99)
        player.setCurrentLevel(stats.prayer, 99)
    }

    /*
     * `[[arena.travel]]` and `[arena] refuse` (BossTravel): the way to a boss across water and the entry's refusal,
     * on a made-up spec with Torfinn's npcs, the Ungael boat and Dragon Slayer II's varbits (cache names).
     */

    /*
     * A plain melee attack's style is its npc's melee type (BossMeleeTypes, rsmod-backlog#1600): NvPCombatScript reads
     * the type from the npc (npc_attack_type), so the spec's `melee_stab` / `melee_slash` / `melee_crush` is written
     * there. Without it every boss's melee was crush.
     */

    /** The plain melee attack's style, for every npc of the spec; a special's style and the other styles don't count. */
    @Test
    fun `a plain melee style becomes its npc's melee type, a special's and the other styles' don't`() {
        val spec = BossSpecLoader.parseText("melee", MELEE)
        check(BossMeleeTypes.styles(spec) == mapOf(MAIN to setOf("stab"))) { "styles: ${BossMeleeTypes.styles(spec)}" }
        check(BossMeleeTypes.byNpc(listOf(spec), emptyMap()) == mapOf(MAIN to "stab")) { "types: ${BossMeleeTypes.byNpc(listOf(spec), emptyMap())}" }
        // No plain melee attack (the special's slash alone, and magic): no type, the npc keeps the game's.
        val none = BossSpecLoader.parseText("melee", MELEE.replace(BITE, ""))
        check(BossMeleeTypes.byNpc(listOf(none), emptyMap()).isEmpty()) { "a special's style counted" }
    }

    /** With `when`, a form's own melee attack is that form's type; one without `when` is every npc's. */
    @Test
    fun `a form's own melee attack gives that form its type`() {
        val spec = BossSpecLoader.parseText("melee", MELEE + FORM_BITE)
        val types = BossMeleeTypes.byNpc(listOf(spec), emptyMap())
        check(types == mapOf(MAIN to "stab", FORM to "stab")) { "types: $types" }
    }

    /** `variants` and `spawns_as` are npcs of the spec too: each gets the plain melee type (red if one drops out). */
    @Test
    fun `a spec's variants and spawns_as get its melee type too`() {
        val text = MELEE.replace("main = \"$MAIN\"\n", "main = \"$MAIN\"\nvariants = [\"$VARIANT\"]\nspawns_as = [\"$SPAWNS_AS\"]\n")
        check(text != MELEE) { "the [npc] table wasn't found in the made-up spec" }
        val types = BossMeleeTypes.byNpc(listOf(BossSpecLoader.parseText("melee", text)), emptyMap())
        check(types == mapOf(MAIN to "stab", VARIANT to "stab", SPAWNS_AS to "stab")) { "types: $types" }
    }

    /** What could never be one type is refused, with the npc and both types in the message. */
    @Test
    fun `melee types that could never be one are refused`() {
        fun refused(specs: List<BossSpec>, toml: Map<String, String> = emptyMap()): String? =
            runCatching { BossMeleeTypes.byNpc(specs, toml) }.exceptionOrNull()?.message
        val stab = BossSpecLoader.parseText("melee", MELEE)
        // Two plain melee types for one npc in one spec.
        val two = refused(listOf(BossSpecLoader.parseText("melee", MELEE + SLASH_TOO)))
        check(two != null && "two plain melee types" in two && "slash" in two && "stab" in two) { "two types in one spec: $two" }
        // A form with its own type and a bite for every npc: two types for the form.
        val form = refused(listOf(BossSpecLoader.parseText("melee", MELEE + FORM_BITE.replace("melee_stab", "melee_slash"))))
        check(form != null && FORM in form) { "the form's two types: $form" }
        // Two specs giving one npc different types.
        val other = BossSpecLoader.parseText("melee2", MELEE.replace("key = \"melee\"", "key = \"melee2\"").replace("melee_stab", "melee_crush"))
        val specs = refused(listOf(stab, other))
        check(specs != null && "melee2" in specs && "melee" in specs && "stab" in specs) { "two specs: $specs" }
        // npcs.toml's attack_type for the npc, another type: refused; the same type: kept.
        val toml = refused(listOf(stab), mapOf(MAIN to "slash"))
        check(toml != null && "npcs.toml" in toml && "slash" in toml) { "npcs.toml: $toml" }
        // A boss whose Kotlin rolls its own type: its spec's style must be that type.
        val crab = BossSpecLoader.parseText("gemstone_crab", MELEE.replace("key = \"melee\"", "key = \"gemstone_crab\""))
        val rolled = refused(listOf(crab))
        check(rolled != null && "its Kotlin rolls crush" in rolled) { "the hard-coded type: $rolled" }
        val crush = BossSpecLoader.parseText("gemstone_crab", MELEE.replace("key = \"melee\"", "key = \"gemstone_crab\"").replace("melee_stab", "melee_crush"))
        check(refused(listOf(crush)) == null) { "the hard-coded boss's own crush refused" }
        check(refused(listOf(stab), mapOf(MAIN to "stab")) == null) { "npcs.toml's own stab refused" }
        // A spec no source names a melee type for is not taken at all.
        val sarachnis = BossSpecLoader.parseText("sarachnis", MELEE.replace("key = \"melee\"", "key = \"sarachnis\""))
        check(BossMeleeTypes.byNpc(listOf(sarachnis), emptyMap()).isEmpty()) { "an unsourced spec's style was taken" }
    }

    /** npcs.toml's `attack_type` is read by npc, in lower case; a row without one gives nothing. */
    @Test
    fun `npcs toml's attack types are read by npc`() {
        val toml = "[[config]]\nnpc = 'a'\nattack_type = 'Stab'\n\n[[config]]\nnpc = 'b'\nexamine = 'No type.'\n"
        check(BossMeleeTypes.attackTypes(toml) == mapOf("a" to "stab")) { "read: ${BossMeleeTypes.attackTypes(toml)}" }
    }

    /** Only Vorkath (travel and refuse) and Galvek (the Pool of Dreams' refusal) use them: every other arena is as before. */
    @Test
    fun `only vorkath and galvek use travel and refuse`() {
        val users =
            (BossSpecLoader.loadAll() + BossSpecLoader.loadQuestBosses())
                .filter { it.arena.travel.isNotEmpty() || it.arena.refuse.isNotEmpty() }
                .map { it.key }
        check(users.sorted() == listOf("galvek", "vorkath")) { "bosses with travel or refuse: $users" }
    }

    /**
     * `refuse.outside` is opt-in: only Galvek's arena has it (Dragon Slayer II's battle shares his deck), so every other
     * arena counts, moves and hits whoever stands in it, as before.
     */
    @Test
    fun `only galvek's refusal is outside`() {
        val users = (BossSpecLoader.loadAll() + BossSpecLoader.loadQuestBosses()).filter { it.arena.refuse.containsKey("outside") }.map { it.key }
        check(users == listOf("galvek")) { "arenas with refuse.outside: $users" }
    }

    /** `[[arena.ways]]` is opt-in: only Vorkath's crater has one (its north ice chunks), so every other arena is as before. */
    @Test
    fun `only vorkath has more ways`() {
        val users = (BossSpecLoader.loadAll() + BossSpecLoader.loadQuestBosses()).filter { it.arena.ways.isNotEmpty() }.map { it.key }
        check(users == listOf("vorkath")) { "arenas with ways: $users" }
    }

    /** A way is read with both landings; one that could never work is refused when the spec is read. */
    @Test
    fun `a way is read, and one that could never work is refused`() {
        val way = BossSpecLoader.parseText("ways", WAYS).arena.ways.single()
        check(way == SpecWay(WAY_LOC, WAY_OP, SpecCoord(3100, 6461, 0), SpecCoord(3100, 6463, 0))) { "the way read: $way" }
        fun refused(text: String): String? = runCatching { BossSpecLoader.parseText("ways", text) }.exceptionOrNull()?.message
        val cases =
            mapOf(
                "no land" to WAYS.replace(WAY_LAND, ""),
                "no out" to WAYS.replace(WAY_OUT, ""),
                "no op" to WAYS.replace("op = \"$WAY_OP\"\n", ""),
                "no target" to WAYS.replace("target = \"$WAY_LOC\"\n", ""),
                "land without a level" to WAYS.replace(WAY_LAND, "land = [3100, 6461]\n"),
                "land on out" to WAYS.replace(WAY_LAND, "land = [3100, 6463, 0]\n"),
                "the entry's loc" to WAYS.replace("target = \"$WAY_LOC\"", "target = \"ungael_crater_entrance\""),
                "the same loc twice" to WAYS + WAY_ROW,
                "no via_entry exit" to WAYS.replace(WAY_EXIT, ""),
                "an unknown key" to WAYS.replace(WAY_OUT, WAY_OUT + "message = \"x\"\n"),
            )
        for ((case, text) in cases) check(refused(text) != null) { "$case: not refused" }
    }

    /** The good spec: no problems, and each row is looked up (its npcs or loc, its option's slot, its ranges). */
    @Test
    fun GameTestState.`travel rows and the refusal are looked up at boot`() =
        runInjectedGameTest(Deps::class, Module) { _ ->
            val spec = BossSpecLoader.parseText("travel", TRAVEL)
            check(BossAttackRules.problems(spec).isEmpty()) { "the good spec: ${BossAttackRules.problems(spec)}" }
            val routes = BossTravel.resolve(spec, travelTypes(cacheTypes.varbits))
            check(routes.size == 2) { "${routes.size} rows looked up" }
            val talk = routes[0]
            check(talk.npcIds.size == 2 && talk.locId == null && talk.offer == OFFER && talk.options == OPTIONS && talk.unless.size == 2) { "the talk row" }
            check(routes[1].locId != null && routes[1].npcIds.isEmpty() && routes[1].offer == null) { "the boat row" }
            val (range, line) = checkNotNull(BossTravel.resolveRefusal(spec, travelTypes(cacheTypes.varbits))) { "no refusal" }
            check(range.range == BossTravel.Range(FREM, FREM_FROM, FREM_UNTIL) && line == REFUSED) { "the refusal: ${range.range} '$line'" }
        }

    /** What could never work is refused when the spec is read (BossAttackRules.problems). */
    @Test
    fun `travel and refuse that could never work are refused`() {
        fun problems(text: String): String = BossAttackRules.problems(BossSpecLoader.parseText("travel", text)).joinToString("; ")
        check(problems(TRAVEL).isEmpty()) { "the good spec: ${problems(TRAVEL)}" }
        check(problems(TRAVEL_ALSO).isEmpty()) { "the good spec with unless_also: ${problems(TRAVEL_ALSO)}" }
        val npcs = "npcs = [\"$TORFINN\", \"$TORFINN_FORM\"]\n"
        val bad =
            listOf(
                "needs one of npcs, loc" to TRAVEL.replace(npcs, ""),
                "needs one of npcs, loc" to TRAVEL.replace(npcs, npcs + "loc = \"$BOAT\"\n"),
                "npcs is a list of npc names" to TRAVEL.replace(npcs, "npcs = []\n"),
                "needs op" to TRAVEL.replace("op = \"Talk-to\"\n", ""),
                "needs to" to TRAVEL.replace("to = [2278, 4034, 0]\noffer", "offer"),
                "offer needs options, two lines" to TRAVEL.replace("options = [\"Yes.\", \"No.\"]\n", "options = [\"Yes.\"]\n"),
                "options needs offer" to TRAVEL.replace("offer = \"$OFFER\"\n", ""),
                "offer is an npc's" to TRAVEL.replace("op = \"Travel\"\n", "op = \"Travel\"\noffer = \"Go?\"\noptions = [\"Yes.\", \"No.\"]\n"),
                "unless is a list of varbit ranges" to TRAVEL.replace(UNLESS, "unless = []\n"),
                "needs varbit" to TRAVEL.replace("{ varbit = \"$QUEST\", ", "{ "),
                "needs from or until" to TRAVEL.replace("{ varbit = \"$FREM\", from = 10 }", "{ varbit = \"$FREM\" }"),
                "is empty: from 130 is not below until 125" to TRAVEL.replace("from = 125, until = 130", "from = 130, until = 125"),
                "is empty: from 10 is not below until 10" to TRAVEL.replace("from = 10, until = 30", "from = 10, until = 10"),
                "unknown key [to]" to TRAVEL.replace("{ varbit = \"$FREM\", from = 10 }", "{ varbit = \"$FREM\", from = 10, to = 3 }"),
                "unless_also needs unless" to TRAVEL_ALSO.replace(UNLESS, ""),
                "unless_also is a list of varbit ranges" to TRAVEL_ALSO.replace(UNLESS_ALSO, "unless_also = []\n"),
                "unless_also[0] is empty: from 205 is not below until 170" to TRAVEL_ALSO.replace("from = 170, until = 205", "from = 205, until = 170"),
                "arena.refuse needs message" to TRAVEL.replace(", message = \"$REFUSED\"", ""),
                "arena.refuse needs an [arena] entry" to TRAVEL.replace(ENTRY, ""),
                "arena.refuse.outside is true or left out" to TRAVEL.replace(", message = \"$REFUSED\"", ", message = \"$REFUSED\", outside = false"),
                "arena.refuse.outside is true or left out" to TRAVEL.replace(", message = \"$REFUSED\"", ", message = \"$REFUSED\", outside = 1"),
            )
        for ((want, text) in bad) {
            check(text != TRAVEL) { "the bad case for '$want' changed nothing" }
            val got = problems(text)
            check(want in got) { "want '$want', got: $got" }
        }
    }

    /** A name the cache doesn't have, or an option the npc or loc doesn't show, fails the boot (BossTravel.resolve). */
    @Test
    fun GameTestState.`an unknown npc, loc, op or varbit fails the boot`() =
        runInjectedGameTest(Deps::class, Module) { _ ->
            val bad =
                listOf(
                    "no npc 'no_such_torfinn'" to TRAVEL.replace("\"$TORFINN_FORM\"", "\"no_such_torfinn\""),
                    "has no op 'No-such-op'" to TRAVEL.replace("op = \"Talk-to\"", "op = \"No-such-op\""),
                    "no loc 'no_such_boat'" to TRAVEL.replace("loc = \"$BOAT\"", "loc = \"no_such_boat\""),
                    "loc '$BOAT' has no op 'No-such-op'" to TRAVEL.replace("op = \"Travel\"", "op = \"No-such-op\""),
                    "no varbit 'no_such_varbit'" to TRAVEL.replace("{ varbit = \"$QUEST\", ", "{ varbit = \"no_such_varbit\", "),
                )
            for ((want, text) in bad) {
                val spec = BossSpecLoader.parseText("travel", text)
                val got = runCatching { BossTravel.resolve(spec, travelTypes(cacheTypes.varbits)) }.exceptionOrNull()?.message.orEmpty()
                check(want in got) { "want '$want', got: '$got'" }
            }
            val noVarbit = BossSpecLoader.parseText("travel", TRAVEL.replace("refuse = { varbit = \"$FREM\"", "refuse = { varbit = \"no_such_varbit\""))
            val got = runCatching { BossTravel.resolveRefusal(noVarbit, travelTypes(cacheTypes.varbits)) }.exceptionOrNull()?.message.orEmpty()
            check("no varbit 'no_such_varbit'" in got) { "the refusal's unknown varbit: '$got'" }
        }

    /**
     * A row yields while every one of its `unless` ranges holds, and the refusal holds in its range: each read on both
     * sides of each end (`from` in, `until` out). The row's claim on Torfinn follows: his Talk-to is the row's when it
     * doesn't yield. Without the keys nothing is claimed and nothing refused (the old way).
     */
    @Test
    fun GameTestState.`a row yields inside its ranges and the refusal holds inside its own, on both sides`() =
        runInjectedGameTest(Deps::class, Module) { _ ->
            val spec = BossSpecLoader.parseText("travel", TRAVEL)
            val talk = BossTravel.resolve(spec, travelTypes(cacheTypes.varbits))[0]
            val quest = cacheTypes.varbits.values.first { it.internalName == QUEST }
            val frem = cacheTypes.varbits.values.first { it.internalName == FREM }
            for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(OPEN.translate(dx, dz))
            advance(ticks = 2)
            val torfinn = spawnNpc(OPEN.translate(0, 2), npcTypes.values.first { it.internalName == TORFINN_FORM })
            val claim = BossTravel.NpcClaim("travel", listOf(talk))
            player.placeAt(OPEN)
            fun set(q: Int, f: Int) {
                VarPlayerIntMapSetter.set(player, quest, q)
                VarPlayerIntMapSetter.set(player, frem, f)
            }
            // The quest varbit's range [125, 130), with the Fremennik varbit in its own [10, ..).
            for ((q, yields) in listOf(124 to false, 125 to true, 129 to true, 130 to false)) {
                set(q, FREM_FROM)
                check(talk.yields(player) == yields) { "quest $q, frem $FREM_FROM: yields ${talk.yields(player)}, want $yields" }
                check(claim.claims(player, torfinn, talk.op) == !yields) { "quest $q: the claim on Torfinn" }
            }
            for ((f, yields) in listOf(FREM_FROM - 1 to false, FREM_FROM to true)) {
                set(QUEST_FROM, f)
                check(talk.yields(player) == yields) { "quest $QUEST_FROM, frem $f: yields ${talk.yields(player)}, want $yields" }
            }
            val (refusal, _) = checkNotNull(BossTravel.resolveRefusal(spec, travelTypes(cacheTypes.varbits)))
            for ((f, holds) in listOf(FREM_FROM - 1 to false, FREM_FROM to true, FREM_UNTIL - 1 to true, FREM_UNTIL to false)) {
                set(0, f)
                check(refusal.holds(player) == holds) { "frem $f: the refusal holds ${refusal.holds(player)}, want $holds" }
            }
            // Without the keys: no rows to claim with, no refusal.
            val without = BossSpecLoader.parseText("travel", TRAVEL.substringBefore(REFUSE_LINE))
            check(BossTravel.resolve(without, travelTypes(cacheTypes.varbits)).isEmpty()) { "rows without [[arena.travel]]" }
            check(BossTravel.resolveRefusal(without, travelTypes(cacheTypes.varbits)) == null) { "a refusal without refuse" }
        }

    /**
     * `unless_also`: the row yields too while every one of its ranges holds (a quest wanting the npc in a second stretch),
     * read on both sides of each end. Without the key the row claims in that stretch (the old way).
     */
    @Test
    fun GameTestState.`a row with unless_also yields in its second stretch too, and without it claims there`() =
        runInjectedGameTest(Deps::class, Module) { _ ->
            val talk = BossTravel.resolve(BossSpecLoader.parseText("travel", TRAVEL_ALSO), travelTypes(cacheTypes.varbits))[0]
            val plain = BossTravel.resolve(BossSpecLoader.parseText("travel", TRAVEL), travelTypes(cacheTypes.varbits))[0]
            check(talk.unlessAlso.size == 1 && plain.unlessAlso.isEmpty()) { "unless_also read: ${talk.unlessAlso.size}, without: ${plain.unlessAlso.size}" }
            val quest = cacheTypes.varbits.values.first { it.internalName == QUEST }
            val frem = cacheTypes.varbits.values.first { it.internalName == FREM }
            for ((q, yields) in listOf(ALSO_FROM - 1 to false, ALSO_FROM to true, ALSO_UNTIL - 1 to true, ALSO_UNTIL to false, QUEST_FROM to true)) {
                VarPlayerIntMapSetter.set(player, quest, q)
                VarPlayerIntMapSetter.set(player, frem, FREM_FROM)
                check(talk.yields(player) == yields) { "unless_also, quest $q: yields ${talk.yields(player)}, want $yields" }
                check(plain.yields(player) == (q == QUEST_FROM)) { "without unless_also, quest $q: yields ${plain.yields(player)}" }
            }
        }

    private fun GameTestScope.travelTypes(varbitList: VarBitTypeList): BossTravel.Types {
        val npcs = npcTypes.values.associateBy { it.internalName }
        val locs = locTypes.values.associateBy { it.internalName }
        val varbits = varbitList.values.associateBy { it.internalName }
        return BossTravel.Types(
            npc = { npcs[it] },
            npcById = { npcTypes.types[it] },
            loc = { locs[it] },
            locById = { locTypes.types[it] },
            varbit = { varbits[it] },
        )
    }

    /** The made-up specs' npc at [at] on an empty test map, as if his arena spawned him. */
    private fun GameTestScope.spawnBoss(at: CoordGrid): Npc {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(at.translate(dx, dz))
        advance(ticks = 2)
        val boss = spawnNpc(at, npcTypes.values.first { it.internalName == MAIN })
        BossArenas.adopt(boss)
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
        /** The made-up specs' npc (7x7). */
        const val MAIN = "duke_sucellus_awake"

        /**
         * Boss specs that use a new key: the boss they were made for, Araxxor (after_style on his drains), Zulrah (her
         * tail and clouds), Robert the Strong (his Strong Arrow's unless_hidden, prayers_off and min_hit) and Dragon Slayer
         * II's rune dragon (his bolts' spotanim: Ds2DragonKeysTest).
         */
        val KEY_USERS: Set<String> =
            setOf(
                "duke_sucellus", "araxxor", "zulrah", "robert_the_strong", "ds2_rune_dragon",
                "general_graardor", "kril_tsutsaroth", "commander_zilyana",
            )

        val NEW_TRIGGER_KEYS = setOf("after_style")
        val NEW_HIT_KEYS = setOf("unless_hidden", "hidden_message", "prayers_off", "min_hit")
        val NEW_SCATTER_KEYS = setOf("style", "prayer_blocks", "stun_ticks", "lands_after_death")
        val NEW_POOL_KEYS = setOf("at_nearest", "nearest", "spread", "spotanim", "end_spotanim", "prayer_drain", "below_hp_percent", "loc_footprint")

        fun usesNewKeys(spec: BossSpec): Boolean =
            spec.specials.any { s ->
                s.trigger.keys.any { it in NEW_TRIGGER_KEYS } ||
                    s.effects.any { e ->
                        when (e.effect) {
                            "hits" -> (e.params["hits"] as? List<*>).orEmpty().any { h -> (h as? Map<*, *>)?.keys?.any { it in NEW_HIT_KEYS } == true }
                            "scatter_strikes" -> e.params.keys.any { it in NEW_SCATTER_KEYS }
                            "lasting_pool" -> e.params.keys.any { it in NEW_POOL_KEYS }
                            else -> false
                        }
                    }
            }

        /**
         * Duke Sucellus's asylum geometry (his fight's test, in his item, reads it on the real map), here on the empty
         * test map: his 7x7 at [SPAWN], a 3x1 pillar at [PILLAR], [BEHIND] south of it, [VISIBLE] in the open.
         */
        val SPAWN = CoordGrid(3036, 6452)
        val PILLAR = CoordGrid(3033, 6444)
        val BEHIND = CoordGrid(3034, 6443)
        val VISIBLE = CoordGrid(3039, 6443)
        const val PILLAR_LOC = "ghorrock_stone01_pillar06"

        /** Away from the pillar: the boss, and the player in the open south of him. */
        val OPEN_BOSS = CoordGrid(3100, 6452)
        val OPEN = CoordGrid(3103, 6448)

        /** at_nearest's tiles: 1 and 3 west of [OPEN] (nearest, then 3 east); nearest = 2 picks the east one. */
        val NEAREST = OPEN.translate(-1, 0)
        val SECOND_NEAREST = OPEN.translate(3, 0)

        const val HELD_HP = 250
        const val GAZE_HIT = 20
        const val GAZE_LANDS = 6
        const val MIN_GAZE = 15
        const val THROWS = 30
        const val STRIKE_HIT = 40
        const val STRIKE_TICKS = 4
        const val STUN_TICKS = 5
        const val POOL_FORMS = 3
        const val HIDDEN_MESSAGE = "You hide from its gaze."
        const val OLD_POOL_LOC = "ghorrock_stone01_pillar06"
        /** Zulrah's venom cloud: one 3x3 loc, walked through. */
        const val CLOUD_LOC = "snakeboss_poisoncloud"

        val HEAD: String =
            "index = 97\nkc_key = \"keys\"\nwiki_page = \"Keys\"\nhooks = [\"spec_attacks\"]\n" +
                "[npc]\nmain = \"$MAIN\"\n[stats.normal]\nhitpoints = 485\n" +
                "[[attacks]]\nname = \"magic\"\nstyle = \"magic\"\nmax_hit = 48\nrange = 10\nspeed = 5\n"

        /** A boss with a plain stab bite, a slash swipe that is a special, and [HEAD]'s magic (#1600). */
        const val BITE = "[[attacks]]\nname = \"bite\"\nstyle = \"melee_stab\"\nmax_hit = 10\nrange = 1\nspeed = 4\n"

        val MELEE: String =
            "key = \"melee\"\ndisplay = \"Melee\"\n" + HEAD + BITE +
                "[[attacks]]\nname = \"swipe\"\nstyle = \"melee_slash\"\nmax_hit = 10\nrange = 1\nspeed = 4\nspecial = \"swipe\"\n" +
                "[[specials]]\nname = \"swipe\"\ntrigger = { passive = true }\nimmediate = true\n" +
                "[[specials.effects]]\neffect = \"hits\"\nparams = { hits = [{ delay = 1 }] }\n"

        /** A second plain melee attack for every npc, slash: with [BITE], two types. */
        const val SLASH_TOO = "[[attacks]]\nname = \"claw\"\nstyle = \"melee_slash\"\nmax_hit = 10\nrange = 1\nspeed = 4\n"

        /** A made-up variant and world spawn of [MAIN] (#1600: they get its melee type too). */
        const val VARIANT = "keys_variant"
        const val SPAWNS_AS = "keys_spawns_as"

        /** A form and its own stab (`when`): with [BITE] for every npc, still one type for it. */
        const val FORM = "keys_form"
        const val FORM_BITE =
            "[[attacks]]\nname = \"form_bite\"\nstyle = \"melee_stab\"\nmax_hit = 10\nrange = 1\nspeed = 4\nwhen = \"$FORM\"\n" +
                "[[forms]]\nnpc = \"$FORM\"\nhurt_by = [\"melee\"]\n"

        /** The travel spec's cache names: Torfinn on the docks (his base and a form), the Ungael boat, DS2's varbits. */
        const val TORFINN = "torfinn_rellekka"
        const val TORFINN_FORM = "torfinn_travel_rellekka"
        const val BOAT = "ungael_boat"
        const val QUEST = "ds2"
        const val FREM = "ds2_frem"
        const val QUEST_FROM = 125
        const val FREM_FROM = 10
        const val FREM_UNTIL = 30
        const val OFFER = "Shall we sail?"
        val OPTIONS = listOf("Yes.", "No.")
        const val REFUSED = "Not yet."
        const val ENTRY = "entry = { kind = \"loc_op\", target = \"ungael_crater_entrance\", op = \"Climb-over\", land = [3100, 6448, 0] }\n"
        const val REFUSE_LINE = "refuse = "
        const val UNLESS = "unless = [{ varbit = \"$QUEST\", from = 125, until = 130 }, { varbit = \"$FREM\", from = 10 }]\n"

        /** A made-up arena with an entry, a refusal, a Talk-to row that offers the trip and yields, and a loc row. */
        val TRAVEL: String =
            "key = \"travel\"\ndisplay = \"Travel\"\n" + HEAD +
                "[arena]\narea = [[3090, 6440], [3110, 6460], 0]\nspawn = [3100, 6452, 0]\nspawn_mode = \"on_entry\"\n" + ENTRY +
                "refuse = { varbit = \"$FREM\", from = 10, until = 30, message = \"$REFUSED\" }\n" +
                "[[arena.travel]]\nnpcs = [\"$TORFINN\", \"$TORFINN_FORM\"]\nop = \"Talk-to\"\nto = [2278, 4034, 0]\n" +
                "offer = \"$OFFER\"\noptions = [\"Yes.\", \"No.\"]\n" + UNLESS +
                "[[arena.travel]]\nloc = \"$BOAT\"\nop = \"Travel\"\nto = [2641, 3696, 0]\n"

        /** A made-up two-way arena (the travel arena with a via_entry exit) and one more way in, its loc the crater's north chunks. */
        const val WAY_LOC = "ungael_crater_exit_op"
        const val WAY_OP = "Climb-over"
        const val WAY_EXIT = "exit = { kind = \"via_entry\", land = [3100, 6446, 0] }\n"
        const val WAY_LAND = "land = [3100, 6461, 0]\n"
        const val WAY_OUT = "out = [3100, 6463, 0]\n"
        const val WAY_ROW = "[[arena.ways]]\ntarget = \"$WAY_LOC\"\nop = \"$WAY_OP\"\n$WAY_LAND$WAY_OUT"
        val WAYS: String = TRAVEL.replace(ENTRY, ENTRY + WAY_EXIT) + WAY_ROW

        /** The Talk-to row's second stretch (DS2's fleet to its battle won): [ALSO_FROM, ALSO_UNTIL). */
        const val ALSO_FROM = 170
        const val ALSO_UNTIL = 205
        const val UNLESS_ALSO = "unless_also = [{ varbit = \"$QUEST\", from = 170, until = 205 }]\n"
        val TRAVEL_ALSO: String = TRAVEL.replace(UNLESS, UNLESS + UNLESS_ALSO)

        /** A boss with an icicles-like as_attack melee special and magic, and a slam after melee. */
        val AFTER_STYLE: String =
            "key = \"after\"\ndisplay = \"After\"\n" + HEAD +
                "[[attacks]]\nname = \"icicles\"\nstyle = \"magic\"\nmax_hit = 0\nrange = 1\nspeed = 5\nspecial = \"icicles\"\n" +
                "[[specials]]\nname = \"icicles\"\ntrigger = { passive = true }\nimmediate = true\n" +
                "[[specials.effects]]\neffect = \"hits\"\n" +
                "params = { as_attack = true, hits = [{ style = \"melee_crush\", max_hit = 11, delay = 1 }] }\n" +
                "[[specials]]\nname = \"slam\"\ntrigger = { on_attack_percent = 100, after_style = \"melee\" }\n" +
                "[[specials.effects]]\neffect = \"prayers_off\"\n"

        /** A gaze every 5 plain attacks: one magic hit of 20 landing 4 ticks after, unless hidden. */
        val HIDDEN: String =
            "key = \"hidden\"\ndisplay = \"Hidden\"\n" + HEAD +
                "[[attacks]]\nname = \"gaze_attack\"\nstyle = \"magic\"\nmax_hit = 0\nrange = 20\nspeed = 6\nspecial = \"gaze\"\n" +
                "[[specials]]\nname = \"gaze\"\ntrigger = { between_attacks = [5, 5] }\nimmediate = true\n" +
                "[[specials.effects]]\neffect = \"hits\"\n" +
                "params = { hits = [{ style = \"magic\", max_hit = $GAZE_HIT, always_max = true, delay = 4, through_prayer = true, " +
                "unless_hidden = true, hidden_message = \"$HIDDEN_MESSAGE\" }] }\n"

        /** [HIDDEN]'s gaze with prayers_off: it turns the player's prayers off as it lands. */
        val PRAYERS_OFF: String =
            HIDDEN.replace("unless_hidden = true, hidden_message = \"$HIDDEN_MESSAGE\" }", "unless_hidden = true, hidden_message = \"$HIDDEN_MESSAGE\", prayers_off = true }")

        /** impact_height's rock: a ranged hits special without a projectile, its impact drawn at [IMPACT_AT]. */
        const val IMPACT_AT = 124
        const val ROCK = "tzhaar_rock_smash"
        val IMPACT: String =
            "key = \"impact\"\ndisplay = \"Impact\"\n" + HEAD +
                "[[attacks]]\nname = \"rock_attack\"\nstyle = \"ranged\"\nmax_hit = 10\nrange = 10\nspeed = 8\n" +
                "impact_spotanim = \"$ROCK\"\nimpact_height = $IMPACT_AT\nspecial = \"rock\"\n" +
                "[[specials]]\nname = \"rock\"\ntrigger = { passive = true }\nimmediate = true\n" +
                "[[specials.effects]]\neffect = \"hits\"\nparams = { hits = [{ delay = 2 }] }\n"

        /** [HIDDEN]'s gaze rolled, not always its max: from [MIN_GAZE] up to [GAZE_HIT]. */
        val MIN_HIT: String = HIDDEN.replace("max_hit = $GAZE_HIT, always_max = true, ", "max_hit = $GAZE_HIT, min_hit = $MIN_GAZE, ")

        /** sweeping_hazards' wave: Galvek's tsunami numbers (Mod Ash: "70-120 inclusive"). */
        const val WAVE_MIN = 70
        const val WAVE_MAX = 120
        const val SWEEPS = 30
        /** Its 1-tick windup, four 2-tile legs and the hit's tick. */
        const val SWEEP_TICKS = 8

        /**
         * One 1-tile wave after his magic, 10 south of [OPEN] (from his spawn [OPEN_BOSS]: 3 east, 6 south ... 4 south
         * of the player then north), sweeping 2 tiles a tick over the player's tile: typeless, 70 to 120.
         */
        val WAVE: String =
            "key = \"wave\"\ndisplay = \"Wave\"\n" + HEAD +
                "[[specials]]\nname = \"wave\"\ntrigger = { on_attack_percent = 100 }\n" +
                "effect = \"sweeping_hazards\"\n" +
                "params = { npc = \"vardorvis_axe\", size = 1, paths = [[${OPEN.x - OPEN_BOSS.x}, ${OPEN.z - OPEN_BOSS.z - 6}, 0, 1]], " +
                "steps = [2, 2, 2, 2], windup_ticks = 1, count_by_hp = [[0, 1]], max_hit = $WAVE_MAX, min_hit = $WAVE_MIN, style = \"typeless\" }\n"

        /**
         * [WAVE] and a second hazard in its column 2 tiles behind it (its own start tile): two hazards of one sweep, both
         * passing over the player within [SWEEP_TICKS].
         */
        val TWO_WAVES: String =
            WAVE.replace(
                "paths = [[${OPEN.x - OPEN_BOSS.x}, ${OPEN.z - OPEN_BOSS.z - 6}, 0, 1]], ",
                "paths = [[${OPEN.x - OPEN_BOSS.x}, ${OPEN.z - OPEN_BOSS.z - 6}, 0, 1], [${OPEN.x - OPEN_BOSS.x}, ${OPEN.z - OPEN_BOSS.z - 8}, 0, 1]], ",
            ).replace("count_by_hp = [[0, 1]]", "count_by_hp = [[0, 2]]")

        /** A strike after his magic on the player's own tile: 40, melee, a quarter blocked by the prayer. */
        val SCATTER: String =
            "key = \"scatter\"\ndisplay = \"Scatter\"\n" + HEAD +
                "[[specials]]\nname = \"strike\"\ntrigger = { on_attack_percent = 100 }\n" +
                "[[specials.effects]]\neffect = \"scatter_strikes\"\n" +
                "params = { count = [1, 1], radius = 0, land_ticks = 2, damage = [$STRIKE_HIT, $STRIKE_HIT], style = \"melee\", prayer_blocks = 25 }\n"

        /** A gas after his magic: the 3x3 round the second nearest of two tiles, draining 4 prayer, only below half. */
        val POOL: String =
            "key = \"pool\"\ndisplay = \"Pool\"\n" + HEAD +
                "[[specials]]\nname = \"gas\"\ntrigger = { on_attack_percent = 100 }\n" +
                "[[specials.effects]]\neffect = \"lasting_pool\"\n" +
                "params = { at_nearest = [[${NEAREST.x}, ${NEAREST.z}], [${SECOND_NEAREST.x}, ${SECOND_NEAREST.z}]], nearest = 2, spread = 1, " +
                "delay_ticks = 1, ticks = 10, damage = [0, 0], prayer_drain = 4, spotanim = \"spotanim_duke_vent_01_spawn_01\", " +
                "end_spotanim = \"spotanim_duke_vent_01_despawn_01\", below_hp_percent = 50 }\n"
    }
}
