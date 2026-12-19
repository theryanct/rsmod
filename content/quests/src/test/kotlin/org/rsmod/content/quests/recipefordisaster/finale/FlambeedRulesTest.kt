package org.rsmod.content.quests.recipefordisaster.finale

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

/** Flambeed without a game world. Expected values are written out from the OSRS Wiki page named beside each. */
class FlambeedRulesTest {
    /** Wiki "Flambeed": "max hit = 25"; the Nightmare Zone page has 13 for the melee, checked in game by RfdFinaleFlambeedTest. */
    @Test
    fun `max hit`() = assertEquals(25, FlambeedRules.MAX_SPELL, "Flambeed: spell max hit")

    /** Wiki "Flambeed": "attack speed = 4". */
    @Test
    fun `attack speed`() = assertEquals(4, FlambeedRules.SPEED, "Flambeed: ticks between attacks")

    /** Wiki "Flambeed": "a fairly strong melee attack and close-range Magic"; keeping away stops both. */
    @Test
    fun `both attacks up close, none from afar`() {
        assertFalse(FlambeedRules.casts(close = false) { error("Flambeed: a roll from afar") }, "Flambeed: cast from afar")
        // Authored: the Wiki gives no odds; ours are 1 in 3.
        val casts =
            (0 until 3).map { rolled ->
                FlambeedRules.casts(close = true) { oneIn ->
                    assertEquals(3, oneIn, "Flambeed: one spell in this many close attacks")
                    rolled
                }
            }
        assertEquals(listOf(true, false, false), casts, "Flambeed: casts up close, for each roll")
    }

    /** Wiki "Flambeed", Drops: 5 Cake, always. */
    @Test
    fun `drop`() {
        assertEquals("cake", FlambeedRules.drop.internalName, "Flambeed: drop")
        assertEquals(5, FlambeedRules.DROP_COUNT, "Flambeed: cakes dropped")
    }
}
