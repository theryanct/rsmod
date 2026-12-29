package org.rsmod.api.player

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState

/** rsmod-backlog#1110: GameTestScope.advanceUntil rechecks its predicate after the last advance. */
class AdvanceUntilTest {
    @Test
    fun GameTestState.`a predicate that turns true after the last advance passes`() = runGameTest {
        var calls = 0
        // False before each of the 3 advances, true after the third.
        advanceUntil({ ++calls > 3 }, timeoutTicks = 3)
        assertEquals(4, calls)
    }
}
