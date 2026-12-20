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
    fun `nothing in their specs is refused`() {
        val specs: List<BossSpec> = bosses.map { BossSpecLoader.load(it.key) }
        assertEquals(emptyList<String>(), specs.flatMap { BossAttackRules.problems(it) })
    }
}
