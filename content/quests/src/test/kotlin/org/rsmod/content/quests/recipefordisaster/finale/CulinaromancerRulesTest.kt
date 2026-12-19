package org.rsmod.content.quests.recipefordisaster.finale

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

/** The Culinaromancer without a game world. Expected values are written out from the OSRS Wiki page named beside each. */
class CulinaromancerRulesTest {
    /** Wiki "Culinaromancer": "25 (Magic), 11 (Crush)". RfdFinaleCulinaromancerTest checks the 11 in game. */
    @Test
    fun `max hit`() = assertEquals(25, CulinaromancerRules.MAX_SPELL, "Culinaromancer: spell max hit")

    /** Wiki "Culinaromancer": "attack speed = 4". */
    @Test
    fun `attack speed`() = assertEquals(4, CulinaromancerRules.SPEED, "Culinaromancer: ticks between attacks")

    /** Wiki "Culinaromancer": "a flat 1 in 3 chance of hitting the player successfully". */
    @Test
    fun `one spell in three lands`() {
        val lands =
            (0 until 3).map { rolled ->
                CulinaromancerRules.lands { oneIn ->
                    assertEquals(3, oneIn, "Culinaromancer: one hit in this many spells")
                    rolled
                }
            }
        assertEquals(1, lands.count { it }, "Culinaromancer: hits out of every three rolls")
    }

    /** Wiki "Culinaromancer": "he won't be able to hit you if you keep your distance". */
    @Test
    fun `both attacks up close, none from afar`() {
        assertFalse(CulinaromancerRules.casts(close = false) { error("Culinaromancer: a roll from afar") }, "Culinaromancer: cast from afar")
        // Authored: the Wiki gives no odds; ours are 1 in 2.
        val casts =
            (0 until 2).map { rolled ->
                CulinaromancerRules.casts(close = true) { oneIn ->
                    assertEquals(2, oneIn, "Culinaromancer: one spell in this many close attacks")
                    rolled
                }
            }
        assertEquals(listOf(true, false), casts, "Culinaromancer: casts up close, for each roll")
    }

    /** Wiki "Culinaromancer", Drops, 100%: Cake. */
    @Test
    fun `drop`() = assertEquals("cake", CulinaromancerRules.drop.internalName, "Culinaromancer: drop")
}
