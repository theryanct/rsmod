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

    /**
     * A keyframe ("maya") seq has no delays: it plays its keyframe range, end - start client cycles
     * of 20 ms, rounded up to ticks. Before, it read 0 ticks, so NpcDeath refused a death on one.
     */
    @Test
    fun `a keyframe seq plays its keyframe range`() {
        // npc_muspah_death_01 (9939) 0..210: 4.2 s, 7 ticks.
        assertEquals(7, seqTickDuration(ShortArray(0), 0, 210))
        // npc_rat_boss_death_01 0..150: 5; npc_vardorvis_01_death_01 0..120: 4; amoxliatl_death 0..60: 2.
        assertEquals(5, seqTickDuration(ShortArray(0), 0, 150))
        assertEquals(4, seqTickDuration(ShortArray(0), 0, 120))
        assertEquals(2, seqTickDuration(ShortArray(0), 0, 60))
        // A part of a cycle's tick still counts: 1 cycle is 1 tick, 31 cycles are 2.
        assertEquals(1, seqTickDuration(ShortArray(0), 0, 1))
        assertEquals(2, seqTickDuration(ShortArray(0), 0, 31))
        // A range not starting at 0 counts from its start.
        assertEquals(1, seqTickDuration(ShortArray(0), 30, 60))
    }

    @Test
    fun `no delays and no range is 0, and delays win over a range`() {
        assertEquals(0, seqTickDuration(ShortArray(0), 0, 0))
        assertEquals(0, seqTickDuration(ShortArray(0), 60, 60))
        assertEquals(1, seqTickDuration(shortArrayOf(4, 4, 4, 4), 0, 210))
    }
}
