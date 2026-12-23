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
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossAttackRules
import org.rsmod.content.bosses.toolkit.BossSpecAttacks
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid

/**
 * `between_attacks` (Amoxliatl, Wiki "Amoxliatl/Strategies": "After 2-4 standard attacks, Amoxliatl will use one of
 * her special attacks, the first being random, then alternating"; on the pathway to her platform only Icicle Crash). The
 * count is driven here the way the engine does: [BossSpecAttacks.countBetween] for a plain attack (NpcAttackHitEvent),
 * [BossSpecAttacks.usedBetween] when the due special is the attack.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BossBetweenAttacksTest {
    class Deps @Inject constructor(val attacks: BossSpecAttacks, val npcTypes: NpcTypeList)

    @Test
    fun GameTestState.`a special comes after 2 to 4 plain attacks, the first at random, then each in turn`() =
        runInjectedGameTest(Deps::class, Module) { deps ->
            val boss = deps.boss(BETWEEN)
            stand(OPEN)
            val fired = fight(deps.attacks, boss, attacks = 60)
            assertTrue(fired.size >= 12) { "too few specials in 60 attacks: $fired" }
            // The plain attacks before each.
            assertTrue(fired.all { it.first in 2..4 }) { "plain attacks between: $fired" }
            val names = fired.map { it.second }
            assertTrue(names.zipWithNext().all { (a, b) -> a != b }) { "not alternating: $names" }
        }

    @Test
    fun GameTestState.`in the not_in box only the other special comes, and the turn goes on after`() =
        runInjectedGameTest(Deps::class, Module) { deps ->
            val boss = deps.boss(BETWEEN)
            stand(PATH)
            val onPath = fight(deps.attacks, boss, attacks = 30).map { it.second }
            assertTrue(onPath.isNotEmpty() && onPath.all { it == "icicle" }) { "on the pathway: $onPath" }
            stand(OPEN)
            // Icicle was last: the next is ice.
            val off = fight(deps.attacks, boss, attacks = 5).map { it.second }
            assertTrue(off.firstOrNull() == "ice") { "off the pathway after icicle: $off" }
        }

    @Test
    fun GameTestState.`a due pick stays until it is used`() =
        runInjectedGameTest(Deps::class, Module) { deps ->
            val boss = deps.boss(BETWEEN)
            stand(OPEN)
            repeat(4) { deps.attacks.countBetween(boss) }
            val first = deps.attacks.dueBetween(boss, player)
            assertTrue(first != null) { "nothing due after 4 plain attacks" }
            repeat(5) {
                val again = deps.attacks.dueBetween(boss, player)
                assertTrue(again?.name == first!!.name) { "the pick changed: ${first.name} -> ${again?.name}" }
            }
            deps.attacks.usedBetween(boss, first!!)
            assertTrue(deps.attacks.dueBetween(boss, player) == null && deps.attacks.plainSinceSpecial(boss) == 0) { "the count didn't start again" }
        }

    /**
     * `group`, `first_after`, `by_hp`, `not_after` (Duke Sucellus, Wiki "Duke Sucellus/Strategies": his gaze after every
     * five standard attacks; his gas flare three after the first gaze, then every 5, 4 below 75%, 3 below 25%, never
     * straight after a gaze). Without groups the two would share one count and alternate.
     */
    @Test
    fun GameTestState.`two groups count on their own, from first_after, by hitpoints, never straight after not_after`() =
        runInjectedGameTest(Deps::class, Module) { deps ->
            val boss = deps.boss(GROUPS)
            stand(OPEN)
            val fired = fight(deps.attacks, boss, attacks = 14).map { it.second }
            // Plain 1-5, gaze; 6-8 plain (flare due at 8 plain from the start), flare; 9-10, gaze (5 after the last).
            assertTrue(fired.take(3) == listOf("gaze", "flare", "gaze")) { "full hitpoints: $fired" }
            // Its own count: 3 plain attacks since the flare, the gaze between not counted.
            val sinceFlare = deps.attacks.plainSince(boss, "flare")
            assertTrue(sinceFlare == 3) { "plain attacks since the flare: $sinceFlare" }
            // Below 25%: the flare comes every 3 plain attacks, and never as the attack straight after a gaze.
            assertTrue(boss.baseHitpointsLvl > 0) { "the test npc has no hitpoints level" }
            boss.hitpoints = boss.baseHitpointsLvl / 5
            val low = attacksAfter(deps.attacks, boss, attacks = 40)
            val flares = low.withIndex().filter { it.value == "flare" }.map { it.index }
            assertTrue(flares.size >= 6) { "too few flares below 25%: $low" }
            for (i in flares) assertTrue(i == 0 || low[i - 1] != "gaze") { "a flare straight after a gaze at $i: $low" }
            val gaps = flares.zipWithNext().map { (a, b) -> low.subList(a + 1, b).count { it == "plain" } }
            assertTrue(gaps.all { it in 3..4 }) { "plain attacks between flares below 25% (3, or 4 when a gaze took the turn): $gaps / $low" }
        }

    /**
     * The same two specials without the new keys: the old draw. They share one count, so one of them comes after every
     * five plain attacks, and they take turns in file order from a first drawn at random.
     */
    @Test
    fun GameTestState.`without groups two between_attacks specials share one count and take turns`() =
        runInjectedGameTest(Deps::class, Module) { deps ->
            val plain =
                GROUPS.replace(", group = \"gaze\"", "")
                    .replace(", group = \"flare\", first_after = 8, by_hp = [[75, 4], [25, 3]], not_after = [\"gaze\"]", "")
            // The keys as written ("key = \"groups\"" names the spec, not a key).
            check(listOf("group =", "first_after =", "by_hp =", "not_after =").none { it in plain }) { "keys left: $plain" }
            val boss = deps.boss(plain)
            stand(OPEN)
            val seen = attacksAfter(deps.attacks, boss, attacks = 36)
            val specials = seen.withIndex().filter { it.value != "plain" }
            assertTrue(specials.size == 6) { "one special after every five plain attacks: $seen" }
            assertTrue(specials.map { it.index } == listOf(5, 11, 17, 23, 29, 35)) { "a shared count of five: $seen" }
            val names = specials.map { it.value }
            assertTrue(names.zipWithNext().all { (a, b) -> a != b } && names.toSet() == setOf("gaze", "flare")) { "they don't take turns: $names" }
        }

    /** Every attack of [boss]: "plain" or the special's name, the engine's way. */
    private fun GameTestScope.attacksAfter(engine: BossSpecAttacks, boss: Npc, attacks: Int): List<String> {
        BossSpecEngine.alwaysTrigger = false
        return List(attacks) {
            val due = engine.dueBetween(boss, player)
            if (due != null) {
                engine.usedBetween(boss, due)
                due.name
            } else {
                engine.countBetween(boss)
                "plain"
            }
        }
    }

    @Test
    fun `groups, first_after, by_hp and not_after that could never work are refused`() {
        fun problems(text: String): String = BossAttackRules.problems(BossSpecLoader.parseText("groups", text)).joinToString("; ")
        check(problems(GROUPS).isEmpty()) { "the good spec: ${problems(GROUPS)}" }
        val bad =
            listOf(
                "group is a name" to GROUPS.replace("group = \"gaze\"", "group = 3"),
                "first_after is a number from 1" to GROUPS.replace("first_after = 8", "first_after = 0"),
                "by_hp is [[percent, count]" to GROUPS.replace("by_hp = [[75, 4], [25, 3]]", "by_hp = [[25, 3], [75, 4]]"),
                "by_hp is [[percent, count]" to GROUPS.replace("by_hp = [[75, 4], [25, 3]]", "by_hp = [[75, 0]]"),
                "not_after names between_attacks specials" to GROUPS.replace("not_after = [\"gaze\"]", "not_after = [\"nothing\"]"),
                "not_after can't name the special itself" to GROUPS.replace("not_after = [\"gaze\"]", "not_after = [\"flare\"]"),
                "need the same count" to
                    GROUPS + "[[attacks]]\nname = \"flare2_attack\"\nstyle = \"magic\"\nmax_hit = 0\nrange = 10\nspeed = 5\nspecial = \"flare2\"\n" +
                        "[[specials]]\nname = \"flare2\"\ntrigger = { between_attacks = [5, 5], group = \"flare\" }\nimmediate = true\neffect = \"prayers_off\"\n",
            )
        for ((expected, text) in bad) check(expected in problems(text)) { "$expected: ${problems(text)}" }
    }

    @Test
    fun `between_attacks that could never work is refused`() {
        fun problems(text: String): String = BossAttackRules.problems(BossSpecLoader.parseText("between", text)).joinToString("; ")
        check(problems(BETWEEN).isEmpty()) { "the good spec: ${problems(BETWEEN)}" }
        // A list of pairs, not a map: two cases share their expected message.
        val bad =
            listOf(
                "between_attacks is [lo, hi], from 1" to BETWEEN.replace("between_attacks = [2, 4] }\nimmediate = true\neffect = \"prayers_off\"", "between_attacks = [0, 4] }\nimmediate = true\neffect = \"prayers_off\""),
                "between_attacks is [lo, hi], from 1" to BETWEEN.replace("trigger = { between_attacks = [2, 4] }\nimmediate = true\neffect = \"prayers_off\"", "trigger = { between_attacks = [4, 2] }\nimmediate = true\neffect = \"prayers_off\""),
                "the same count" to BETWEEN.replace("between_attacks = [2, 4], not_in", "between_attacks = [2, 5], not_in"),
                "not_in is [[x1, z1], [x2, z2]]" to BETWEEN.replace("not_in = [[1372, 4510], [1376, 4512]]", "not_in = [[1376, 4512], [1372, 4510]]"),
                "one has to be always open" to BETWEEN.replace("trigger = { between_attacks = [2, 4] }", "trigger = { between_attacks = [2, 4], not_in = [[1, 1], [2, 2]] }"),
                "trigger not_in needs between_attacks" to BETWEEN.replace("between_attacks = [2, 4], not_in", "on_attack_percent = 5, not_in"),
                "exactly one attack" to BETWEEN.replace("special = \"ice\"\n", ""),
                "needs immediate" to BETWEEN.replace("immediate = true\neffect = \"breakable_blocks\"", "effect = \"breakable_blocks\""),
                "can't go with every_attacks" to
                    BETWEEN + "[[attacks]]\nname = \"tri\"\nstyle = \"magic\"\nmax_hit = 0\nrange = 10\nspeed = 8\nspecial = \"tri\"\n" +
                        "[[specials]]\nname = \"tri\"\ntrigger = { every_attacks = 5 }\nimmediate = true\neffect = \"prayers_off\"\n",
            )
        for ((expected, text) in bad) check(expected in problems(text)) { "$expected: ${problems(text)}" }
    }

    /** The boss of [text], registered with [attacks]; a fresh npc that never fought. */
    private fun Deps.boss(text: String): Npc {
        val spec = BossSpecLoader.parseText("between", text)
        attacks.registerBetween(spec)
        return Npc(npcTypes.values.first { it.internalName == spec.npc.main }, CoordGrid(1362, 4510))
    }

    private fun GameTestScope.stand(at: CoordGrid) {
        allocZoneCollision(at)
        player.placeAt(at)
    }

    /**
     * [attacks] more attacks of [boss] at the player, each the special due on it or a plain one, counted the engine's
     * way. Each special fired: the plain attacks before it and its name.
     */
    private fun GameTestScope.fight(engine: BossSpecAttacks, boss: Npc, attacks: Int): List<Pair<Int, String>> {
        val fired = ArrayList<Pair<Int, String>>()
        BossSpecEngine.alwaysTrigger = false
        repeat(attacks) {
            val due = engine.dueBetween(boss, player)
            if (due != null) {
                fired += engine.plainSinceSpecial(boss) to due.name
                engine.usedBetween(boss, due)
            } else {
                engine.countBetween(boss)
            }
        }
        return fired
    }

    private object Module : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
            install(PrayerModule())
        }
    }

    private fun assertTrue(ok: Boolean, message: () -> String) = check(ok, message)

    private companion object {
        /** In her arena, off the pathway; on the pathway (the not_in box). */
        val OPEN = CoordGrid(1358, 4510)
        val PATH = CoordGrid(1374, 4511)

        /** Shaped like Amoxliatl: Icicle Crash and Unstable Ice after 2-4 plain attacks; no Unstable Ice on the pathway. */
        const val BETWEEN =
            "key = \"between\"\nindex = 99\ndisplay = \"Between\"\nkc_key = \"between\"\nwiki_page = \"Between\"\nhooks = [\"spec_attacks\"]\n" +
                "[npc]\nmain = \"amoxliatl\"\n[stats.normal]\nhitpoints = 520\n" +
                "[[attacks]]\nname = \"magic\"\nstyle = \"magic\"\nmax_hit = 22\nrange = 10\nspeed = 8\n" +
                "[[attacks]]\nname = \"icicle_attack\"\nstyle = \"magic\"\nmax_hit = 34\nrange = 10\nspeed = 8\nspecial = \"icicle\"\n" +
                "[[attacks]]\nname = \"ice_attack\"\nstyle = \"magic\"\nmax_hit = 0\nrange = 10\nspeed = 8\nspecial = \"ice\"\n" +
                "[[specials]]\nname = \"icicle\"\ntrigger = { between_attacks = [2, 4] }\nimmediate = true\neffect = \"prayers_off\"\n" +
                "[[specials]]\nname = \"ice\"\ntrigger = { between_attacks = [2, 4], not_in = [[1372, 4510], [1376, 4512]] }\n" +
                "immediate = true\neffect = \"breakable_blocks\"\n" +
                "params = { npc = \"amoxliatl_ice_block\", count = [1, 4], ticks = 15, heal = [16, 25], pool = { loc = \"amoxliatl_ice\", ticks = 30, damage = [6, 10] } }\n"

        /** Shaped like Duke Sucellus: a gaze every 5 plain attacks; a gas flare first after 8, then 5, 4 below 75%, 3 below 25%, never straight after a gaze. */
        const val GROUPS =
            "key = \"groups\"\nindex = 98\ndisplay = \"Groups\"\nkc_key = \"groups\"\nwiki_page = \"Groups\"\nhooks = [\"spec_attacks\"]\n" +
                "[npc]\nmain = \"duke_sucellus_awake\"\n[stats.normal]\nhitpoints = 485\n" +
                "[[attacks]]\nname = \"magic\"\nstyle = \"magic\"\nmax_hit = 48\nrange = 10\nspeed = 5\n" +
                "[[attacks]]\nname = \"gaze_attack\"\nstyle = \"magic\"\nmax_hit = 0\nrange = 20\nspeed = 6\nspecial = \"gaze\"\n" +
                "[[attacks]]\nname = \"flare_attack\"\nstyle = \"magic\"\nmax_hit = 0\nrange = 20\nspeed = 5\nspecial = \"flare\"\n" +
                "[[specials]]\nname = \"gaze\"\ntrigger = { between_attacks = [5, 5], group = \"gaze\" }\nimmediate = true\neffect = \"prayers_off\"\n" +
                "[[specials]]\nname = \"flare\"\n" +
                "trigger = { between_attacks = [5, 5], group = \"flare\", first_after = 8, by_hp = [[75, 4], [25, 3]], not_after = [\"gaze\"] }\n" +
                "immediate = true\neffect = \"prayers_off\"\n"
    }
}
