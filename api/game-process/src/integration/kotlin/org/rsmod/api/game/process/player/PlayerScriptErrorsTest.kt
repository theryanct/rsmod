package org.rsmod.api.game.process.player

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.utils.logging.GameExceptionHandler

/** Regression for "script errors must never kick the player" (Ryan rule, 2026-11-28). */
class PlayerScriptErrorsTest {
    @Test
    fun GameTestState.`a script error recovers instead of disconnecting`() = runGameTest {
        val errors = PlayerScriptErrors(mapClock, eventBus, GameExceptionHandler { _, _ -> })
        var ranAfter = false
        errors.guard(player, "input") { error("boom from a packet handler") }
        assertFalse(player.forceDisconnect, "one script error must not kick the player")
        errors.guard(player, "input") { ranAfter = true }
        assertTrue(ranAfter, "the next script still runs")
    }

    @Test
    fun GameTestState.`an error looping every tick still disconnects`() = runGameTest {
        val errors = PlayerScriptErrors(mapClock, eventBus, GameExceptionHandler { _, _ -> })
        repeat(5) { errors.guard(player, "main") { error("loop") } }
        assertTrue(player.forceDisconnect, "loop guard: 5 errors within 10 cycles disconnects")
    }
}
