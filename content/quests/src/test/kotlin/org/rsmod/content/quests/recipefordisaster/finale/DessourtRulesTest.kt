package org.rsmod.content.quests.recipefordisaster.finale

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.game.hit.HitType

/** Dessourt without a game world. Expected values are written out from the OSRS Wiki page named beside each. */
class DessourtRulesTest {
    /**
     * Wiki "Dessourt": "19 (Melee), 5 (Magic)"; "Dessourt (Nightmare Zone)": "Ranged and Magic at the same
     * time, with each hitting 5s". The 19 comes from the npc's stats: RfdFinaleDessourtTest checks it in game.
     */
    @Test
    fun `bananas hit 5 twice, magic and ranged`() {
        assertEquals(5, DessourtRules.BANANA_HIT, "Dessourt: damage of each banana hit")
        assertEquals(2, DessourtRules.bananaTypes.size, "Dessourt: hits of one throw")
        assertEquals(setOf(HitType.Magic, HitType.Ranged), DessourtRules.bananaTypes.toSet(), "Dessourt: banana hit types")
    }

    /** Wiki "Dessourt": "attack speed = 3". */
    @Test
    fun `attack speed`() = assertEquals(3, DessourtRules.SPEED, "Dessourt: ticks between attacks")

    /** Wiki "Dessourt": "a rapid and fairly strong melee attack, as well as a Magic attack". */
    @Test
    fun `bananas from afar, both attacks up close`() {
        // Authored: the Wiki does not say when he throws; ours are always from afar and 1 in 5 up close.
        assertTrue(DessourtRules.throws(close = false) { error("Dessourt: a roll from afar") }, "Dessourt: from afar he did not throw")
        val throws =
            (0 until 5).map { rolled ->
                DessourtRules.throws(close = true) { oneIn ->
                    assertEquals(5, oneIn, "Dessourt: one throw in this many close attacks")
                    rolled
                }
            }
        assertEquals(listOf(true, false, false, false, false), throws, "Dessourt: throws up close, for each roll")
    }

    /** Wiki "Dessourt", Drops, 100%: Chocolate dust. */
    @Test
    fun `drop`() = assertEquals("chocolate_dust", DessourtRules.drop.internalName, "Dessourt: drop")
}
