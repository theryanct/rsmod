package org.rsmod.api.game.process.player

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.utils.logging.GameExceptionHandler
import org.rsmod.game.vars.VarBitOverflowException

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
    fun GameTestState.`a varbit overflow fails under the integration suite, recovers live`() = runGameTest {
        val errors = PlayerScriptErrors(mapClock, eventBus, GameExceptionHandler { _, _ -> })
        assertTrue(VarBitOverflowException.strict, "the integration suite sets rsmod.strictScriptErrors")
        assertThrows(VarBitOverflowException::class.java) {
            errors.guard(player, "main") { throw VarBitOverflowException("4 into a 2-bit varbit") }
        }
        val previous = System.getProperty(VarBitOverflowException.STRICT_PROPERTY)
        try {
            System.setProperty(VarBitOverflowException.STRICT_PROPERTY, "false")
            errors.guard(player, "main") { throw VarBitOverflowException("4 into a 2-bit varbit") }
            assertFalse(player.forceDisconnect, "live: logged and recovered, no kick")
        } finally {
            System.setProperty(VarBitOverflowException.STRICT_PROPERTY, previous ?: "true")
        }
    }

    @Test
    fun GameTestState.`an error looping every tick still disconnects`() = runGameTest {
        val errors = PlayerScriptErrors(mapClock, eventBus, GameExceptionHandler { _, _ -> })
        repeat(5) { errors.guard(player, "main") { error("loop") } }
        assertTrue(player.forceDisconnect, "loop guard: 5 errors within 10 cycles disconnects")
    }
}
