package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossAttackRules
import org.rsmod.content.bosses.toolkit.BossSpecAttacks
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid

/**
 * `[[phases]]` (rsmod-backlog#1337 part 2, for Scurrius): his attacks by his CURRENT hitpoints, so healing takes him back
 * a phase; `on_enter` runs each time he enters one (Wiki Scurrius/Strategies: healed above 30% he "will reset back to
 * phase 2 and attempt to heal again"); his hook's [BossSpecAttacks.limitAttacks] narrows them, a reset clears it.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BossPhasesTest {
    class Deps @Inject constructor(val attacks: BossSpecAttacks, val npcTypes: NpcTypeList)

    @Test
    fun GameTestState.`across the 30 percent line down, up and down each entry runs its hook once`() =
        runInjectedGameTest(Deps::class, Module) { deps ->
            val entered = ArrayList<String>()
            val (spec, boss) = deps.fight(entered)
            fun at(hp: Int): Set<String>? {
                boss.hitpoints = hp
                return deps.attacks.allowedAttacks(boss, player)
            }
            deps.attacks.unanswered.clear()
            check(at(HP) == null && entered.isEmpty()) { "full hitpoints: a phase ran $entered" }
            check(at(EATING_HP) == PHASE_2 && entered == listOf("eat")) { "below 80%: $entered" }
            check(at(EATING_HP - 10) == PHASE_2 && entered == listOf("eat")) { "still phase 2: the hook ran again $entered" }
            check(at(CENTRE_HP) == PHASE_3 && entered == listOf("eat", "centre")) { "below 30%: $entered" }
            check(at(EATING_HP) == PHASE_2 && entered == listOf("eat", "centre", "eat")) { "healed above 30%: $entered" }
            check(at(CENTRE_HP) == PHASE_3 && entered == listOf("eat", "centre", "eat", "centre")) { "down again: $entered" }
            // Exactly at 30%: not below it.
            check(at(HP * 30 / 100) == PHASE_2 && entered.last() == "eat") { "at exactly 30%: $entered" }
            // A registered hook runs once, by itself: it never also goes out as a BossHookEvent.
            check(deps.attacks.unanswered.isEmpty()) { "registered hooks went out as events: ${deps.attacks.unanswered}" }
            deps.attacks.resetPhases(spec)
        }

    @Test
    fun GameTestState.`his hook's limit narrows the phase, everything limited away is nothing, and a reset clears it`() =
        runInjectedGameTest(Deps::class, Module) { deps ->
            val entered = ArrayList<String>()
            val (spec, boss) = deps.fight(entered)
            boss.hitpoints = EATING_HP
            deps.attacks.limitAttacks(boss, setOf("bolts", "tail"))
            val limited = deps.attacks.allowedAttacks(boss, player)
            check(limited == setOf("bolts")) { "phase 2 has no tail: $limited" }
            deps.attacks.limitAttacks(boss, emptySet())
            check(deps.attacks.allowedAttacks(boss, player)?.isEmpty() == true) { "limited away: he must wait" }
            deps.attacks.resetPhases(spec)
            check(deps.attacks.allowedAttacks(boss, player) == PHASE_2) { "the reset kept the limit" }
            // The reset forgot his phase too: he enters it again.
            check(entered == listOf("eat", "eat")) { "after the reset: $entered" }
            deps.attacks.resetPhases(spec)
        }

    /** Scurrius's first phase: tail and bricks only until 80% (Wiki Scurrius/Strategies, Phase one). */
    @Test
    fun GameTestState.`a first phase without a threshold holds above every threshold`() =
        runInjectedGameTest(Deps::class, Module) { deps ->
            val text = PHASED.replace("[[phases]]\nbelow_hp_percent = 80", "[[phases]]\nattacks = [\"tail\", \"bricks\"]\n[[phases]]\nbelow_hp_percent = 80")
            val spec = BossSpecLoader.parseText("phased", text)
            check(BossAttackRules.problems(spec).isEmpty()) { "the start phase: ${BossAttackRules.problems(spec)}" }
            deps.attacks.hook("eat") { _, _ -> }
            deps.attacks.hook("centre") { _, _ -> }
            deps.attacks.registerPhases(spec)
            deps.attacks.resetPhases(spec)
            val boss = Npc(deps.npcTypes.values.first { it.internalName == spec.npc.main }, CoordGrid(3200, 3200))
            boss.hitpoints = HP
            check(deps.attacks.allowedAttacks(boss, player) == setOf("tail", "bricks")) { "full: ${deps.attacks.allowedAttacks(boss, player)}" }
            boss.hitpoints = EATING_HP
            check(deps.attacks.allowedAttacks(boss, player) == PHASE_2) { "below 80%: ${deps.attacks.allowedAttacks(boss, player)}" }
            boss.hitpoints = HP
            check(deps.attacks.allowedAttacks(boss, player) == setOf("tail", "bricks")) { "healed to full: ${deps.attacks.allowedAttacks(boss, player)}" }
            // Only the first may leave it out, and not as the only phase.
            val second = PHASED.replace("[[phases]]\nbelow_hp_percent = 30\n", "[[phases]]\n")
            check("below_hp_percent is from 1 to 99" in BossAttackRules.problems(BossSpecLoader.parseText("phased", second)).joinToString()) { "a second phase without one" }
            val alone = PHASED.substringBefore("[[phases]]") + "[[phases]]\nattacks = [\"tail\"]\n"
            check("needs a phase after it" in BossAttackRules.problems(BossSpecLoader.parseText("phased", alone)).joinToString()) { "a lone start phase" }
            deps.attacks.resetPhases(spec)
        }

    @Test
    fun GameTestState.`a boss without phases uses every attack`() =
        runInjectedGameTest(Deps::class, Module) { deps ->
            // Another npc than the phased tests' (their registration must not count here).
            val spec = BossSpecLoader.parseText("plain", PHASED.substringBefore("[[phases]]").replace("rat_boss_instance", "rat_boss_normal"))
            deps.attacks.registerPhases(spec)
            val boss = Npc(deps.npcTypes.values.first { it.internalName == spec.npc.main }, CoordGrid(3200, 3200))
            boss.hitpoints = 1
            check(deps.attacks.allowedAttacks(boss, player) == null) { "a boss without phases was limited" }
        }

    /**
     * `speed` (Duke Sucellus, Wiki: below 25% "his attack speed increases", every 4 ticks instead of 5): read before each
     * attack, so healed back above the line it is his own again. A boss without the key is unchanged. His fight's
     * test, in his item, times it in a fight.
     */
    @Test
    fun GameTestState.`a phase speed holds below its line, and healed back above it his own again`() =
        runInjectedGameTest(Deps::class, Module) { deps ->
            val spec = BossSpecLoader.parseText("phased", PHASED.replace("on_enter = \"centre\"\n", "on_enter = \"centre\"\nspeed = 3\n"))
            deps.attacks.hook("eat") { _, _ -> }
            deps.attacks.hook("centre") { _, _ -> }
            check(BossAttackRules.problems(spec).isEmpty()) { "the good spec: ${BossAttackRules.problems(spec)}" }
            deps.attacks.registerPhases(spec)
            deps.attacks.resetPhases(spec)
            val boss = Npc(deps.npcTypes.values.first { it.internalName == spec.npc.main }, CoordGrid(3200, 3200))
            fun speedAt(hp: Int): Int? {
                boss.hitpoints = hp
                return deps.attacks.phaseSpeed(boss)
            }
            check(speedAt(HP) == null) { "full hitpoints: ${speedAt(HP)}" }
            check(speedAt(EATING_HP) == null) { "the phase without speed: ${speedAt(EATING_HP)}" }
            check(speedAt(CENTRE_HP) == 3) { "below 30%: ${speedAt(CENTRE_HP)}" }
            check(speedAt(EATING_HP) == null) { "healed back above 30%: ${speedAt(EATING_HP)}" }
            check(speedAt(CENTRE_HP) == 3) { "below 30% again: ${speedAt(CENTRE_HP)}" }
            deps.attacks.resetPhases(spec)
            // Without the key: the same phases, never a speed.
            val plain = BossSpecLoader.parseText("phased", PHASED)
            deps.attacks.registerPhases(plain)
            boss.hitpoints = CENTRE_HP
            check(deps.attacks.phaseSpeed(boss) == null) { "a phase without speed changed it" }
            deps.attacks.resetPhases(plain)
        }

    @Test
    fun `a phase speed that could never work is refused`() {
        fun problems(text: String): String = BossAttackRules.problems(BossSpecLoader.parseText("phased", text)).joinToString("; ")
        val good = PHASED.replace("on_enter = \"centre\"\n", "on_enter = \"centre\"\nspeed = 3\n")
        check(problems(good).isEmpty()) { "the good spec: ${problems(good)}" }
        // Slower is fine too.
        val slower = good.replace("speed = 3\n", "speed = 6\n")
        check(problems(slower).isEmpty()) { "a slower phase: ${problems(slower)}" }
        val bad =
            listOf(
                "speed is a number of ticks from 1" to good.replace("speed = 3\n", "speed = 0\n"),
                "speed is a number of ticks from 1" to good.replace("speed = 3\n", "speed = \"fast\"\n"),
                "it changes nothing" to good.replace("speed = 3\n", "speed = 4\n"),
                "no plain attack in the phase" to
                    good.replace("[[attacks]]\nname = \"fur\"\nstyle = \"ranged\"\nmax_hit = 7\nrange = 10\nspeed = 4\n", "[[attacks]]\nname = \"fur\"\nstyle = \"ranged\"\nmax_hit = 7\nrange = 10\nspeed = 4\nspecial = \"furry\"\n")
                        .replace("[[attacks]]\nname = \"bolts\"\nstyle = \"magic\"\nmax_hit = 8\nrange = 10\nspeed = 4\n", "[[attacks]]\nname = \"bolts\"\nstyle = \"magic\"\nmax_hit = 8\nrange = 10\nspeed = 4\nspecial = \"furry\"\n") +
                        "[[specials]]\nname = \"furry\"\ntrigger = { passive = true }\nimmediate = true\neffect = \"prayers_off\"\n",
            )
        for ((expected, text) in bad) check(expected in problems(text)) { "$expected: ${problems(text)}" }
    }

    /**
     * `at` and `reset_defence` (Galvek: he moves to a side of the ship each phase, and "will reset his Defence to its
     * original level after every phase"): entering a phase, from either side, he is moved to its tile and his lowered
     * Defence is back at base. Without the keys he stays where he is and his Defence stays lowered (the old way).
     */
    @Test
    fun GameTestState.`entering a phase moves him to its tile and resets his defence, without the keys neither`() =
        runInjectedGameTest(Deps::class, Module) { deps ->
            val spec = BossSpecLoader.parseText("phased", MOVED)
            deps.attacks.hook("eat") { _, _ -> }
            deps.attacks.hook("centre") { _, _ -> }
            check(BossAttackRules.problems(spec).isEmpty()) { "the good spec: ${BossAttackRules.problems(spec)}" }
            deps.attacks.registerPhases(spec)
            deps.attacks.resetPhases(spec)
            for (tile in listOf(START, EAT_AT, CENTRE_AT)) allocZoneCollision(tile)
            val boss = Npc(deps.npcTypes.values.first { it.internalName == spec.npc.main }, START)
            fun enter(hp: Int) {
                boss.defenceLvl = LOWERED
                boss.hitpoints = hp
                deps.attacks.allowedAttacks(boss, player)
            }
            enter(EATING_HP)
            check(boss.coords == EAT_AT) { "below 80%: he is at ${boss.coords}, not $EAT_AT" }
            check(boss.defenceLvl == boss.baseDefenceLvl) { "below 80%: defence ${boss.defenceLvl}, not ${boss.baseDefenceLvl}" }
            // Still in it: no move, no reset (a lowering lands between his attacks).
            boss.coords = START
            enter(EATING_HP - 10)
            check(boss.coords == START && boss.defenceLvl == LOWERED) { "still phase 2: moved to ${boss.coords}, defence ${boss.defenceLvl}" }
            enter(CENTRE_HP)
            check(boss.coords == CENTRE_AT && boss.defenceLvl == boss.baseDefenceLvl) { "below 30%: ${boss.coords}, defence ${boss.defenceLvl}" }
            // Healed back above 30%: phase 2 again, from the other side.
            enter(EATING_HP)
            check(boss.coords == EAT_AT && boss.defenceLvl == boss.baseDefenceLvl) { "healed back: ${boss.coords}, defence ${boss.defenceLvl}" }
            deps.attacks.resetPhases(spec)
            // Without the keys: the same phases, he stays and his Defence stays lowered.
            val plain = BossSpecLoader.parseText("phased", PHASED)
            deps.attacks.registerPhases(plain)
            deps.attacks.resetPhases(plain)
            val other = Npc(deps.npcTypes.values.first { it.internalName == plain.npc.main }, START)
            for (hp in listOf(EATING_HP, CENTRE_HP)) {
                other.defenceLvl = LOWERED
                other.hitpoints = hp
                deps.attacks.allowedAttacks(other, player)
                check(other.coords == START && other.defenceLvl == LOWERED) { "without the keys at $hp: ${other.coords}, defence ${other.defenceLvl}" }
            }
            deps.attacks.resetPhases(plain)
        }

    @Test
    fun `at and reset_defence that could never work are refused`() {
        fun problems(text: String): String = BossAttackRules.problems(BossSpecLoader.parseText("phased", text)).joinToString("; ")
        check(problems(MOVED).isEmpty()) { "the good spec: ${problems(MOVED)}" }
        val eat = "at = [${EAT_AT.x}, ${EAT_AT.z}, 0]"
        val bad =
            listOf(
                "phase 1: at is [x, z, level]" to MOVED.replace(eat, "at = [${EAT_AT.x}, ${EAT_AT.z}]"),
                "phase 1: at is [x, z, level]" to MOVED.replace(eat, "at = \"bow\""),
                "phase 1: at puts none of his tiles in the arena" to MOVED.replace(eat, "at = [3300, 3300, 0]"),
                "phase 1: at puts none of his tiles in the arena" to MOVED.replace(eat, "at = [${EAT_AT.x}, ${EAT_AT.z}, 1]"),
                "phase 1: at needs an [arena] area" to MOVED.replace(ARENA, ""),
                "phase 2: reset_defence is true or left out" to MOVED.replace("at = [3210, 3210, 0]\nreset_defence = true", "at = [3210, 3210, 0]\nreset_defence = 1"),
            )
        for ((expected, text) in bad) check(expected in problems(text)) { "$expected: ${problems(text)}" }
        // His size counts: a tile just west of the arena with his 3x3 reaching in is fine.
        val reaching = MOVED.replace(eat, "at = [${ARENA_SW.x - 2}, ${EAT_AT.z}, 0]").replace("[npc]\n", "[npc]\nsize = 3\n")
        check(problems(reaching).isEmpty()) { "a 3x3 reaching into the arena: ${problems(reaching)}" }
        // A first phase without a threshold starts the fight at his own Defence: reset_defence there changes nothing. A
        // first phase with one (MOVED's, below 80%) is entered from the fight above it, so it may.
        val first = MOVED.replace("[[phases]]\nbelow_hp_percent = 80", "[[phases]]\nattacks = [\"tail\"]\nreset_defence = true\n[[phases]]\nbelow_hp_percent = 80")
        check("phase 1: reset_defence on his first phase changes nothing" in problems(first)) { "on phase 1: ${problems(first)}" }
        val firstAt = MOVED.replace("[[phases]]\nbelow_hp_percent = 80", "[[phases]]\nattacks = [\"tail\"]\nat = [3200, 3200, 0]\n[[phases]]\nbelow_hp_percent = 80")
        check(problems(firstAt).isEmpty()) { "at on a first phase without a threshold: ${problems(firstAt)}" }
    }

    @Test
    fun GameTestState.`phases that could never work are refused`() =
        runInjectedGameTest(Deps::class, Module) { deps ->
            fun problems(text: String): String = BossAttackRules.problems(BossSpecLoader.parseText("phased", text)).joinToString("; ")
            check(problems(PHASED).isEmpty()) { "the good spec: ${problems(PHASED)}" }
            val bad =
                mapOf(
                    "below_hp_percent is from 1 to 99" to PHASED.replace("below_hp_percent = 80", "below_hp_percent = 100"),
                    "goes down from phase to phase" to PHASED.replace("below_hp_percent = 30", "below_hp_percent = 80"),
                    "no attack 'swipe'" to PHASED.replace("attacks = [\"bolts\", \"fur\"]\non_enter = \"centre\"", "attacks = [\"swipe\"]\non_enter = \"centre\""),
                    "transform is not built yet" to PHASED.replace("on_enter = \"centre\"", "on_enter = \"centre\"\ntransform = \"rat_boss_normal\""),
                    "attacks is empty" to PHASED.replace("attacks = [\"bolts\", \"fur\"]\non_enter = \"centre\"", "attacks = []\non_enter = \"centre\""),
                    "need the spec_attacks hook" to PHASED.replace("hooks = [\"spec_attacks\"]", "hooks = []"),
                )
            for ((expected, text) in bad) check(expected in problems(text)) { "$expected: ${problems(text)}" }
            // A listed boss's hook nobody registers here and his spec doesn't name in hooks.
            val text = PHASED.replace("on_enter = \"eat\"", "on_enter = \"nobody_eats\"")
            val unregistered = runCatching { deps.attacks.check(BossSpecLoader.parseText("phased", text)) }.exceptionOrNull()
            check(unregistered is BossSpecException && "the phase hook 'nobody_eats' isn't in the spec's hooks" in unregistered.message.orEmpty()) {
                "unregistered hook: $unregistered"
            }
            // Named in hooks: his own script answers its BossHookEvent, whatever order the scripts start in.
            val named = text.replace("hooks = [\"spec_attacks\"]", "hooks = [\"spec_attacks\", \"nobody_eats\", \"centre\"]")
            val ok = runCatching { deps.attacks.check(BossSpecLoader.parseText("phased", named)) }.exceptionOrNull()
            check(ok == null) { "a hook his spec names: $ok" }
            // ...but nobody answers it here: the engine records it (and logs an error), never silently nothing.
            val spec = BossSpecLoader.parseText("phased", named)
            deps.attacks.registerPhases(spec)
            deps.attacks.resetPhases(spec)
            val boss = Npc(deps.npcTypes.values.first { it.internalName == spec.npc.main }, CoordGrid(3200, 3200))
            boss.hitpoints = EATING_HP
            deps.attacks.unanswered.clear()
            deps.attacks.allowedAttacks(boss, player)
            check(deps.attacks.unanswered == listOf("rat_boss_instance:nobody_eats")) { "unanswered: ${deps.attacks.unanswered}" }
            deps.attacks.resetPhases(spec)
        }

    /** The boss of [PHASED], its hooks writing into [entered]; a fresh npc. */
    private fun Deps.fight(entered: MutableList<String>): Pair<BossSpec, Npc> {
        val spec = BossSpecLoader.parseText("phased", PHASED)
        attacks.hook("eat") { _, _ -> entered += "eat" }
        attacks.hook("centre") { _, _ -> entered += "centre" }
        attacks.check(spec)
        attacks.registerPhases(spec)
        attacks.resetPhases(spec)
        val npc = Npc(npcTypes.values.first { it.internalName == spec.npc.main }, CoordGrid(3200, 3200))
        check(npc.baseHitpointsLvl == HP) { "the test npc has ${npc.baseHitpointsLvl} hitpoints, not $HP" }
        return spec to npc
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
        /** rat_boss_instance's hitpoints (Wiki Scurrius, solo). */
        const val HP = 500
        /** 32%: below 80, above 30. */
        const val EATING_HP = 160
        /** 28%. */
        const val CENTRE_HP = 140
        val PHASE_2 = setOf("bolts", "fur", "bricks")
        val PHASE_3 = setOf("bolts", "fur")

        /** Below 80%: his tile (in the arena below). */
        val EAT_AT = CoordGrid(3205, 3205, 0)
        /** Below 30%. */
        val CENTRE_AT = CoordGrid(3210, 3210, 0)
        /** Where the moved boss starts, inside the arena. */
        val START = CoordGrid(3200, 3200, 0)
        val ARENA_SW = CoordGrid(3195, 3195, 0)
        /** A Defence below his base (any lowering). */
        const val LOWERED = 1
        const val ARENA = "[arena]\narea = [[3195, 3195], [3215, 3215], 0]\nspawn = [3200, 3200, 0]\n"
        /** [PHASED] with `at` and `reset_defence` on both phases, in an arena. */
        val MOVED =
            PHASED.replace("on_enter = \"eat\"\n", "on_enter = \"eat\"\nat = [3205, 3205, 0]\nreset_defence = true\n")
                .replace("on_enter = \"centre\"\n", "on_enter = \"centre\"\nat = [3210, 3210, 0]\nreset_defence = true\n") + ARENA

        /** Shaped like solo Scurrius: tail until 80%, then eating (no tail), then the centre (bolts and fur only). */
        const val PHASED =
            "key = \"phased\"\nindex = 99\ndisplay = \"Phased\"\nkc_key = \"phased\"\nwiki_page = \"Phased\"\nhooks = [\"spec_attacks\"]\n" +
                "[npc]\nmain = \"rat_boss_instance\"\n[stats.normal]\nhitpoints = 500\n" +
                "[[attacks]]\nname = \"tail\"\nstyle = \"melee_slash\"\nmax_hit = 13\nspeed = 4\n" +
                "[[attacks]]\nname = \"bolts\"\nstyle = \"magic\"\nmax_hit = 8\nrange = 10\nspeed = 4\n" +
                "[[attacks]]\nname = \"fur\"\nstyle = \"ranged\"\nmax_hit = 7\nrange = 10\nspeed = 4\n" +
                "[[attacks]]\nname = \"bricks\"\nstyle = \"magic\"\nmax_hit = 0\nrange = 10\nspeed = 4\n" +
                "[[phases]]\nbelow_hp_percent = 80\nattacks = [\"bolts\", \"fur\", \"bricks\"]\non_enter = \"eat\"\n" +
                "[[phases]]\nbelow_hp_percent = 30\nattacks = [\"bolts\", \"fur\"]\non_enter = \"centre\"\n"
    }
}
