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
        assertEquals(listOf(HitType.Magic, HitType.Ranged), DessourtRules.bananaTypes, "Dessourt: banana hit types")
    }

    /** Wiki "Dessourt": "attack speed = 3". */
    @Test
    fun `attack speed`() = assertEquals(3, DessourtRules.SPEED, "Dessourt: ticks between attacks")

    /** Wiki "Dessourt": "a rapid and fairly strong melee attack, as well as a Magic attack". */
    @Test
    fun `bananas from afar, both attacks up close`() {
        assertTrue(DessourtRules.throws(close = false) { 1 }, "Dessourt: from afar he did not throw")
        val throws = (0 until 5).map { rolled -> DessourtRules.throws(close = true) { rolled } }
        // Authored: the Wiki gives no odds; ours are 1 in 5.
        assertEquals(5, DessourtRules.CLOSE_THROW_ONE_IN, "Dessourt: one throw in this many close attacks")
        assertEquals(listOf(true, false, false, false, false), throws, "Dessourt: throws up close, for each roll")
    }

    /** Wiki "Dessourt", Drops, 100%: Chocolate dust. */
    @Test
    fun `drop`() = assertEquals("chocolate_dust", DessourtRules.drop.internalName, "Dessourt: drop")
}
