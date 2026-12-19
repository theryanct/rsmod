package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What the strict walk accepts as natural healing across a relog ([regainedOneHitpoint]): one point up, nothing else. */
class RelogHitpointTest {
    @Test
    fun `one regained hitpoint is no loss`() {
        assertTrue(regainedOneHitpoint("hitpoints", "70/61/7376270", "70/62/7376270"))
        assertTrue(regainedOneHitpoint("hitpoints", "70/69/7376270", "70/70/7376270"))
    }

    @Test
    fun `a real loss still fails`() {
        for (after in listOf("70/60/7376270", "70/0/7376270", "1/1/0", null)) {
            assertFalse(regainedOneHitpoint("hitpoints", "70/61/7376270", after), "61 -> $after")
        }
    }

    @Test
    fun `a larger jump still fails`() {
        for (after in listOf("70/63/7376270", "70/70/7376270")) {
            assertFalse(regainedOneHitpoint("hitpoints", "70/61/7376270", after), "61 -> $after")
        }
        assertFalse(regainedOneHitpoint("hitpoints", "70/70/7376270", "70/71/7376270"), "above the level")
    }

    @Test
    fun `a changed level or xp still fails`() {
        assertFalse(regainedOneHitpoint("hitpoints", "70/61/7376270", "71/62/7376270"), "level")
        assertFalse(regainedOneHitpoint("hitpoints", "70/61/7376270", "70/62/7376269"), "xp")
    }

    @Test
    fun `no other stat may change`() {
        for (stat in listOf("prayer", "attack", "agility")) {
            assertFalse(regainedOneHitpoint(stat, "70/61/7376270", "70/62/7376270"), stat)
        }
    }
}
