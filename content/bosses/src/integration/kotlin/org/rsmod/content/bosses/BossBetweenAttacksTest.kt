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
    }
}
