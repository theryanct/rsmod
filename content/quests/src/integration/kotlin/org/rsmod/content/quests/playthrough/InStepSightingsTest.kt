package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The per-tick in-step spawn credit (PT 3, the Gardener spawned and killed inside one dig). No game needed. */
class InStepSightingsTest {
    private val gardener = Any()
    private val other = Any()
    private val qhIds = setOf(GARDENER_ID)

    private fun s(key: Any = gardener, id: Int = GARDENER_ID, x: Int = 3000, alive: Boolean = true, shown: Boolean = true) =
        InStepSightings.Sample(key, x, 3383, 0, id, id, alive, shown)

    private fun credited(sightings: InStepSightings, value: Int = 3): Boolean =
        sightings.matches(sightings.take(value), 2999, 3383, 0, 8, qhIds)

    @Test
    fun `pass - QH's npc seen alive and shown on 2 consecutive ticks`() {
        val t = InStepSightings()
        t.sample(3, listOf(s()))
        t.sample(3, listOf(s()))
        assertTrue(credited(t))
    }

    @Test
    fun `must-fail - matching npc visible 1 tick only`() {
        val t = InStepSightings()
        t.sample(3, listOf(s()))
        t.sample(3, emptyList())
        assertFalse(credited(t))
    }

    @Test
    fun `must-fail - a different npc spawned in-step at the QH point`() {
        val t = InStepSightings()
        t.sample(3, listOf(s(key = other, id = OTHER_ID)))
        t.sample(3, listOf(s(key = other, id = OTHER_ID)))
        assertFalse(credited(t))
    }

    @Test
    fun `must-fail - seen only while dead (0 hp)`() {
        val t = InStepSightings()
        t.sample(3, listOf(s(alive = false)))
        t.sample(3, listOf(s(alive = false)))
        assertFalse(credited(t))
    }

    @Test
    fun `must-fail - never shown (no models or op)`() {
        val t = InStepSightings()
        t.sample(3, listOf(s(shown = false)))
        t.sample(3, listOf(s(shown = false)))
        assertFalse(credited(t))
    }

    @Test
    fun `must-fail - a gap tick resets the streak`() {
        val t = InStepSightings()
        t.sample(3, listOf(s()))
        t.sample(3, emptyList())
        t.sample(3, listOf(s()))
        assertFalse(credited(t))
    }

    @Test
    fun `must-fail - streaks never span steps`() {
        val t = InStepSightings()
        t.sample(3, listOf(s()))
        t.endStep()
        t.sample(3, listOf(s()))
        assertFalse(credited(t))
    }

    @Test
    fun `must-fail - out of radius`() {
        val t = InStepSightings()
        t.sample(3, listOf(s(x = 3010)))
        t.sample(3, listOf(s(x = 3010)))
        assertFalse(credited(t))
    }

    @Test
    fun `credit goes to the value read at the tick that completes the streak`() {
        val t = InStepSightings()
        t.sample(3, listOf(s()))
        t.sample(4, listOf(s()))
        assertFalse(credited(t, 3))
        assertTrue(credited(t, 4))
    }

    @Test
    fun `take removes the value's credits`() {
        val t = InStepSightings()
        t.sample(3, listOf(s()))
        t.sample(3, listOf(s()))
        assertEquals(1, t.take(3).size)
        assertEquals(0, t.take(3).size)
    }

    private companion object {
        const val GARDENER_ID = 3651 // pirate_irate_gardener
        const val OTHER_ID = 3276 // falador_gardener2
    }
}
