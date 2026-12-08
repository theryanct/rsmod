package org.rsmod.content.skills.construction

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState

/**
 * The costume window's slot layout (cs2 poh_costumes_drawalternates), which turns a click's comsub
 * back into the piece drawn there, and the cache enums the window draws (Ryan 12-07: the real
 * costume room UI, not a chat menu).
 */
@Execution(ExecutionMode.SAME_THREAD)
class PohCostumeLayoutTest {
    /** Set 100 = members 1, 2, 3; 2 has alternates [20, 21]; 3 has the one alternate 30. */
    private val fake =
        object : PohCostumeLayout.Enums {
            override fun members(obj: Int): List<Int>? = if (obj == 100) listOf(1, 2, 3) else null

            override fun alternates(obj: Int): List<Int>? = if (obj == 2) listOf(20, 21) else null

            override fun alternate(obj: Int): Int? = if (obj == 3) 30 else null

            override fun oneOf(obj: Int): Boolean = obj == ONE_OF
        }

    @Test
    fun `nothing stored draws each member greyed, hidden alternates keep their slots`() {
        val row = PohCostumeLayout.row(100, fake) { 0 }
        // 1 at 4; 2's alternates hidden (5, 6), 2 at 7; 3's alternate hidden (8), 3 at 9.
        assertEquals(mapOf(4 to 1, 7 to 2, 9 to 3), row.slots)
    }

    @Test
    fun `stored alternates draw from the enum's last entry and replace the member`() {
        val stored = setOf(20, 21, 30)
        val row = PohCostumeLayout.row(100, fake) { if (it in stored) 1 else 0 }
        // 21 then 20 (reversed), 2 not stored -> its slot hidden; 30, then 3 hidden.
        assertEquals(mapOf(4 to 1, 5 to 21, 6 to 20, 8 to 30), row.slots)
    }

    @Test
    fun `a one-of member stops at its first stored alternate`() {
        val oneOf =
            object : PohCostumeLayout.Enums by fake {
                override fun oneOf(obj: Int): Boolean = obj == 2
            }
        val row = PohCostumeLayout.row(100, oneOf) { if (it == 20 || it == 21) 1 else 0 }
        assertEquals(mapOf(4 to 1, 5 to 21, 7 to 3), row.slots)
        assertEquals(setOf(1, 2, 20, 21, 3, 30), PohCostumeLayout.reachable(100, fake))
    }

    @Test
    fun GameTestState.`every costume window enum is in the cache`() = runGameTest {
        val ids = listOf(3289, 3290, 3291, 3292, 3299) + PohCostumeEnums.TREASURE_CHEST
        val missing = ids.filter { (cacheTypes.enums[it]?.primitiveMap?.size ?: 0) == 0 }
        assertTrue(missing.isEmpty()) { "costume enums missing or empty: $missing" }
        for (kind in PohCostumeLocs.byKind.keys) {
            assertTrue(PohCostumeEnums.forTier(kind, 3).isNotEmpty()) { "$kind has no enum" }
        }
        assertEquals(1, PohCostumeEnums.highestTier("treasure_chest", 1))
        assertEquals(5, PohCostumeEnums.highestTier("treasure_chest", 3))
        assertEquals(-1, PohCostumeEnums.highestTier("cape_rack", 3))
    }

    private companion object {
        const val ONE_OF = -1
    }
}
