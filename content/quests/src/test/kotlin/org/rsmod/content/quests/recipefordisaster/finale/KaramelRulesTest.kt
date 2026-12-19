package org.rsmod.content.quests.recipefordisaster.finale

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Karamel without a game world. Expected values are written out from the OSRS Wiki page named beside each. */
class KaramelRulesTest {
    /** Wiki "Karamel": "max hit = 7x2 (Magic), 20 (Ranged)". */
    @Test
    fun `max hits`() {
        assertEquals(2, KaramelRules.SPELL_HITS, "Karamel: hits of one spell")
        assertEquals(7, KaramelRules.MAX_SPELL, "Karamel: max of each spell hit")
        assertEquals(20, KaramelRules.MAX_BOLT, "Karamel: crossbow max hit")
    }

    /** Wiki "Karamel": "attack speed = 3". */
    @Test
    fun `attack speed`() = assertEquals(3, KaramelRules.SPEED, "Karamel: ticks between attacks")

    /** Wiki "Karamel (Nightmare Zone)": "draining their levels by 3 each time". */
    @Test
    fun `her spell drains 3 levels`() {
        assertEquals(96, KaramelRules.drained(99), "Karamel: level 99 after one spell")
        assertEquals(1, KaramelRules.drained(4), "Karamel: level 4 after one spell")
    }

    /** Wiki "Nightmare Zone": she drains Prayer "until 3 or less points are left". Authored: so do the others. */
    @Test
    fun `3 levels or less are not drained`() {
        for (level in 0..3) assertEquals(level, KaramelRules.drained(level), "Karamel: level $level after one spell")
    }

    /** Wiki "Karamel": in melee distance "she will prioritise using her ranged attack instead". */
    @Test
    fun `spell from afar, mostly crossbow up close`() {
        assertTrue(KaramelRules.casts(close = false) { error("Karamel: a roll from afar") }, "Karamel: from afar she did not cast")
        // Authored: the Wiki gives no odds; ours are 1 in 3.
        val casts =
            (0 until 3).map { rolled ->
                KaramelRules.casts(close = true) { oneIn ->
                    assertEquals(3, oneIn, "Karamel: one spell in this many close attacks")
                    rolled
                }
            }
        assertEquals(listOf(true, false, false), casts, "Karamel: casts up close, for each roll")
    }

    /** Wiki "Karamel", Drops, 100%: Choc-ice. */
    @Test
    fun `drop`() = assertEquals("elid_choc_ice", KaramelRules.drop.internalName, "Karamel: drop")
}
