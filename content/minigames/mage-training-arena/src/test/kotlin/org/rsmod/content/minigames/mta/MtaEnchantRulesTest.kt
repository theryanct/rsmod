package org.rsmod.content.minigames.mta

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.content.minigames.mta.MtaEnchantRules

/** The Wiki's Enchanting Chamber examples (Lvl-4: 4, 8 on the tenth, 6 / 10 with the bonus). */
class MtaEnchantRulesTest {
    @Test
    fun `a shape gives the spell level and counts towards the tenth`() {
        assertEquals(4 to 1, MtaEnchantRules.shape(level = 4, count = 0, bonus = false))
        assertEquals(4 to 9, MtaEnchantRules.shape(level = 4, count = 8, bonus = false))
    }

    @Test
    fun `the tenth shape doubles and resets the count`() {
        assertEquals(8 to 0, MtaEnchantRules.shape(level = 4, count = 9, bonus = false))
    }

    @Test
    fun `the bonus shape adds two after doubling`() {
        assertEquals(6 to 1, MtaEnchantRules.shape(level = 4, count = 0, bonus = true))
        assertEquals(10 to 0, MtaEnchantRules.shape(level = 4, count = 9, bonus = true))
    }

    @Test
    fun `a dragonstone gives twice the level`() {
        assertEquals(2, MtaEnchantRules.dragonstone(1))
        assertEquals(14, MtaEnchantRules.dragonstone(7))
    }

    @Test
    fun `orbs are stored up to the cap and pay per twenty`() {
        assertEquals(4000, MtaEnchantRules.addOrbs(3990, 28))
        assertEquals(2 to 5, MtaEnchantRules.rewards(45))
        assertEquals(200 to 0, MtaEnchantRules.rewards(4000))
    }
}
