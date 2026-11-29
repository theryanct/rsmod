package org.rsmod.content.minigames.mta

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.content.minigames.mta.MtaGraveyardRules

/** The Wiki's Creature Graveyard numbers (16 bananas / 8 peaches a point, 3 a deposit at most). */
class MtaGraveyardRulesTest {
    @Test
    fun `a pile gives four of a type before the next`() {
        val types = (0 until 20).map { MtaGraveyardRules.typeAt(it) }
        assertEquals(listOf(0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 0, 0, 0, 0), types)
        assertEquals(0, MtaGraveyardRules.next(15))
    }

    @Test
    fun `a peach is two portions`() {
        assertEquals(16, MtaGraveyardRules.portions(bananas = 0, peaches = 8))
        assertEquals(20, MtaGraveyardRules.portions(bananas = 10, peaches = 5))
    }

    @Test
    fun `16 portions are exactly one point`() {
        assertEquals(1, MtaGraveyardRules.points(16, roll = 0))
        assertEquals(1, MtaGraveyardRules.points(16, roll = 15))
    }

    @Test
    fun `a remainder is a percent chance of one more`() {
        // 8 bananas: 50% one point. 20 bananas: 25% two points, else one.
        assertEquals(1, MtaGraveyardRules.points(8, roll = 7))
        assertEquals(0, MtaGraveyardRules.points(8, roll = 8))
        assertEquals(2, MtaGraveyardRules.points(20, roll = 3))
        assertEquals(1, MtaGraveyardRules.points(20, roll = 4))
    }

    @Test
    fun `a deposit scores three at most`() {
        // 27 peaches are worth the same as 24.
        assertEquals(3, MtaGraveyardRules.points(MtaGraveyardRules.portions(0, 27), roll = 0))
        assertEquals(3, MtaGraveyardRules.points(MtaGraveyardRules.portions(0, 24), roll = 15))
    }
}
