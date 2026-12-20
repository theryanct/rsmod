package org.rsmod.content.quests.bosses

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossAttackRules

/**
 * The quest bosses with a single attack and nothing else, read from their specs by the boss template's own code. The
 * numbers are written out from each one's OSRS Wiki page.
 */
class PlainQuestBossRulesTest {
    private class Expected(val key: String, val hitpoints: Int, val style: String, val maxHit: Int, val speed: Int, val lastBlowBackTo: Int? = null)

    private val bosses =
        listOf(
            Expected("khazard_warlord", 170, "melee_crush", 10, 4),
            Expected("witchs_experiment_1", 21, "melee_crush", 2, 4),
            Expected("witchs_experiment_2", 31, "melee_crush", 3, 4),
            Expected("witchs_experiment_3", 41, "melee_slash", 4, 4),
            Expected("witchs_experiment_4", 51, "melee_stab", 5, 4),
            Expected("nazastarool_zombie", 70, "melee_slash", 9, 4),
            Expected("nazastarool_skeleton", 70, "melee_slash", 8, 4),
            Expected("nazastarool_ghost", 80, "melee_slash", 9, 4),
            Expected("the_kendal", 50, "melee_crush", 9, 4),
            Expected("sand_snake", 60, "melee_crush", 3, 4),
            Expected("trapped_soul", 30, "melee_crush", 4, 4),
            Expected("tanglefoot", 102, "melee_slash", 11, 4),
            Expected("tree_spirit", 85, "melee_crush", 10, 4),
            Expected("skeleton_hellhound_myreque", 55, "melee_crush", 12, 4),
            Expected("black_knight_titan", 142, "melee_crush", 15, 7, lastBlowBackTo = 142),
            Expected("me", 45, "melee_crush", 9, 4),
            Expected("me_female", 45, "melee_crush", 9, 4),
            Expected("king_roald", 75, "melee_crush", 3, 4, lastBlowBackTo = 1),
            Expected("chronozon", 60, "melee_slash", 18, 4, lastBlowBackTo = 60),
            Expected("bouncer", 116, "melee_stab", 13, 4),
            Expected("the_everlasting", 230, "melee_crush", 24, 6),
            Expected("the_untouchable", 90, "melee_crush", 26, 6),
            Expected("black_demon_grand_tree", 157, "melee_slash", 16, 4),
        )

    @Test
    fun `one melee attack as the wiki has it, and only next to the player`() {
        for (boss in bosses) {
            val spec = BossSpecLoader.load(boss.key)
            val attack = spec.attacks.single()
            assertEquals(listOf(boss.style, boss.maxHit, boss.speed), listOf(attack.style, attack.maxHit, attack.speed), boss.key)
            assertEquals(boss.hitpoints, (spec.normal["hitpoints"] as Number).toInt(), boss.key)
            assertNull(BossAttackRules.choose(spec.attacks, spec.singleWithoutRoll, close = false) { 0 }, "${boss.key}: from afar")
            assertEquals(emptyList<Any>(), spec.specials + spec.forms, boss.key)
            assertEquals(boss.lastBlowBackTo, spec.npc.lastBlowBackTo, boss.key)
        }
    }

    @Test
    fun `the evil chicken only uses magic, next to the player and from afar`() {
        val spec = BossSpecLoader.load("evil_chicken")
        val attack = spec.attacks.single()
        assertEquals(listOf("magic", 21, 4), listOf(attack.style, attack.maxHit, attack.speed))
        assertEquals(120, (spec.normal["hitpoints"] as Number).toInt())
        for (close in listOf(true, false)) {
            assertEquals(attack, BossAttackRules.choose(spec.attacks, spec.singleWithoutRoll, close) { 0 })
        }
        assertEquals(emptyList<Any>(), spec.specials + spec.forms)
    }

    @Test
    fun `nothing in their specs is refused`() {
        val specs: List<BossSpec> = (bosses.map { it.key } + "evil_chicken").map { BossSpecLoader.load(it) }
        assertEquals(emptyList<String>(), specs.flatMap { BossAttackRules.problems(it) })
    }
}
