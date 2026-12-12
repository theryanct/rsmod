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
        val t = InStepSightings().apply { startStep(3) }
        t.sample(3, listOf(s()))
        t.sample(3, listOf(s()))
        assertTrue(credited(t))
    }

    @Test
    fun `must-fail - matching npc visible 1 tick only`() {
        val t = InStepSightings().apply { startStep(3) }
        t.sample(3, listOf(s()))
        t.sample(3, emptyList())
        assertFalse(credited(t))
    }

    @Test
    fun `must-fail - a different npc spawned in-step at the QH point`() {
        val t = InStepSightings().apply { startStep(3) }
        t.sample(3, listOf(s(key = other, id = OTHER_ID)))
        t.sample(3, listOf(s(key = other, id = OTHER_ID)))
        assertFalse(credited(t))
    }

    @Test
    fun `must-fail - seen only while dead (0 hp)`() {
        val t = InStepSightings().apply { startStep(3) }
        t.sample(3, listOf(s(alive = false)))
        t.sample(3, listOf(s(alive = false)))
        assertFalse(credited(t))
    }

    @Test
    fun `must-fail - never shown (no models or op)`() {
        val t = InStepSightings().apply { startStep(3) }
        t.sample(3, listOf(s(shown = false)))
        t.sample(3, listOf(s(shown = false)))
        assertFalse(credited(t))
    }

    @Test
    fun `must-fail - a gap tick resets the streak`() {
        val t = InStepSightings().apply { startStep(3) }
        t.sample(3, listOf(s()))
        t.sample(3, emptyList())
        t.sample(3, listOf(s()))
        assertFalse(credited(t))
    }

    @Test
    fun `must-fail - streaks never span steps`() {
        val t = InStepSightings().apply { startStep(3) }
        t.sample(3, listOf(s()))
        t.startStep(3)
        t.sample(3, listOf(s()))
        assertFalse(credited(t))
    }

    @Test
    fun `must-fail - out of radius`() {
        val t = InStepSightings().apply { startStep(3) }
        t.sample(3, listOf(s(x = 3010)))
        t.sample(3, listOf(s(x = 3010)))
        assertFalse(credited(t))
    }

    @Test
    fun `start value - first live tick at V, then V+1 in the same step, credits V only`() {
        val t = InStepSightings().apply { startStep(3) }
        t.sample(3, listOf(s()))
        t.sample(4, listOf(s()))
        assertTrue(credited(t, 3))
        assertFalse(credited(t, 4)) // V+1 has 1 tick of its own
    }

    @Test
    fun `must-fail - streak first live after the var left V never credits V`() {
        val t = InStepSightings().apply { startStep(3) }
        t.sample(4, listOf(s()))
        t.sample(4, listOf(s()))
        assertFalse(credited(t, 3))
    }

    @Test
    fun `must-fail - dead at V, alive only at V+1 - the first LIVE tick is at V+1`() {
        val t = InStepSightings().apply { startStep(3) }
        t.sample(3, listOf(s(alive = false)))
        t.sample(4, listOf(s()))
        t.sample(4, listOf(s()))
        assertFalse(credited(t, 3))
    }

    @Test
    fun `must-fail - start-value credit still needs V's own QH ids`() {
        val t = InStepSightings().apply { startStep(3) }
        t.sample(3, listOf(s()))
        t.sample(4, listOf(s()))
        assertFalse(t.matches(t.take(3), 2999, 3383, 0, 8, setOf(OTHER_ID)))
    }

    @Test
    fun `V+1 is credited only with its own 2 live ticks at V+1`() {
        val t = InStepSightings().apply { startStep(3) }
        t.sample(3, listOf(s()))
        t.sample(4, listOf(s()))
        t.sample(4, listOf(s()))
        assertTrue(credited(t, 3))
        assertTrue(credited(t, 4))
    }

    @Test
    fun `must-fail - start-value credit needs 2 live ticks in the step`() {
        val t = InStepSightings().apply { startStep(3) }
        t.sample(3, listOf(s()))
        t.startStep(4)
        t.sample(4, listOf(s()))
        assertFalse(credited(t, 3))
    }

    @Test
    fun `must-fail - W then back to V twice never credits V (streak began at W)`() {
        val t = InStepSightings().apply { startStep(3) }
        t.sample(4, listOf(s()))
        t.sample(3, listOf(s()))
        t.sample(3, listOf(s()))
        assertFalse(credited(t, 3))
    }

    @Test
    fun `take removes the value's credits`() {
        val t = InStepSightings().apply { startStep(3) }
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
