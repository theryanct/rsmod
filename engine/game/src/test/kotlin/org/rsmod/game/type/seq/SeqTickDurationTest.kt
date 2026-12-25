package org.rsmod.game.type.seq

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * [tickDuration] reads frame delays unsigned. Eight cache seqs end on a "hold the last pose" frame
 * over 32767 (2893 3993 4305 4338 4775 5449 5456 9006); read signed it came out negative and a death
 * on one (the Kraken's swan_queen_death 3993) threw "Seq tick duration must be positive".
 */
class SeqTickDurationTest {
    @Test
    fun `a hold frame over 32767 is dropped like any trailing delay over 30`() {
        // swan_queen_death (3993): [5 x19, 34464]: (95 + 5) * 20 ms = 2 s, 4 ticks.
        val delays = ShortArray(20) { if (it < 19) 5 else 34464.toShort() }
        assertEquals(4, delays.tickDuration())
    }

    @Test
    fun `ordinary seqs keep their length`() {
        assertEquals(1, shortArrayOf(4, 4, 4, 4).tickDuration())
        assertEquals(2, ShortArray(11) { if (it < 10) 3 else 40 }.tickDuration())
        assertEquals(4, ShortArray(30) { 4 }.tickDuration())
    }
}
