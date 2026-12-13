package org.rsmod.content.quests.playthrough

import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.random.DefaultGameRandom
import org.rsmod.content.quests.dragonslayer2.Ds2FossilMap

/** The House on the Hill map puzzle's rules (cs2 ds2_fossil_map_rotate / _swap), no game needed. */
class Ds2FossilMapTest {
    @Test
    fun `solved layout is solved and has 31 free pieces`() {
        val solved = Ds2FossilMap.solved()
        assertTrue(solved.isSolved())
        assertEquals(31, Ds2FossilMap.FREE.size)
        assertEquals("a1", Ds2FossilMap.slotName(0))
        assertEquals("f6", Ds2FossilMap.slotName(35))
    }

    @Test
    fun `rotate right adds a quarter, left three`() {
        val layout = Ds2FossilMap.solved()
        assertTrue(layout.rotate(0, 1))
        assertEquals(1, layout.angles[0])
        assertFalse(layout.isSolved())
        assertTrue(layout.rotate(0, 2))
        assertEquals(0, layout.angles[0])
        assertTrue(layout.isSolved())
        assertFalse(layout.rotate(0, 3))
    }

    @Test
    fun `stuck slots never rotate or swap`() {
        val layout = Ds2FossilMap.solved()
        for (stuck in Ds2FossilMap.STUCK) {
            assertFalse(layout.rotate(stuck, 1))
            assertFalse(layout.swap(stuck, 0))
            assertFalse(layout.swap(0, stuck))
        }
        assertTrue(layout.isSolved())
    }

    @Test
    fun `a swap moves piece and angle, and swapping back solves`() {
        val layout = Ds2FossilMap.solved()
        layout.angles[2] = 2
        assertTrue(layout.swap(2, 35))
        assertEquals(Ds2FossilMap.FREE.size, layout.pieces[2])
        assertEquals(3, layout.pieces[35])
        assertEquals(2, layout.angles[35])
        assertTrue(layout.swap(35, 2))
        layout.rotate(2, 1)
        layout.rotate(2, 1)
        assertTrue(layout.isSolved())
    }

    @Test
    fun `a shuffle is never solved and keeps every piece once`() {
        repeat(20) { seed ->
            val layout = Ds2FossilMap.shuffled(DefaultGameRandom(Random(seed)))
            assertFalse(layout.isSolved())
            val pieces = Ds2FossilMap.FREE.map { layout.pieces[it] }.sorted()
            assertEquals((1..31).toList(), pieces)
            assertTrue(Ds2FossilMap.STUCK.all { layout.pieces[it] == 0 })
        }
    }
}
