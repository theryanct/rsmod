package org.rsmod.content.other.commands

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ShutdownSaveGateTest {
    @Test
    fun `stuck players are each force-saved once and exit waits for callbacks`() {
        val gate = ShutdownSaveGate<String>(maxSaveWaitTicks = 10)
        val callbacks = mutableMapOf<String, () -> Unit>()
        val saved = mutableListOf<String>()
        val save: (String, () -> Unit) -> Unit = { p, done -> saved += p; callbacks[p] = done }

        assertEquals(2, gate.forceSaveOnce(listOf("god", "alt"), save))
        assertEquals(0, gate.forceSaveOnce(listOf("god", "alt"), save)) // never twice
        assertEquals(listOf("god", "alt"), saved)

        assertFalse(gate.readyToExit())
        callbacks.getValue("god")()
        assertFalse(gate.readyToExit())
        callbacks.getValue("alt")()
        assertTrue(gate.readyToExit())
    }

    @Test
    fun `exit proceeds after the wait limit when a save never calls back`() {
        val gate = ShutdownSaveGate<String>(maxSaveWaitTicks = 3)
        gate.forceSaveOnce(listOf("god")) { _, _ -> }
        assertFalse(gate.readyToExit())
        assertFalse(gate.readyToExit())
        assertTrue(gate.readyToExit())
        assertEquals(1, gate.pendingSaves)
    }

    @Test
    fun `unconfirmed saves are an error only outside a server stop`() {
        assertEquals(UnconfirmedSaves.None, unconfirmedSaves(0, serverStopping = true))
        assertEquals(UnconfirmedSaves.LeftToShutdown, unconfirmedSaves(2, serverStopping = true))
        assertEquals(UnconfirmedSaves.Unconfirmed, unconfirmedSaves(2, serverStopping = false))
    }

    @Test
    fun `no players means ready immediately`() {
        val gate = ShutdownSaveGate<String>(maxSaveWaitTicks = 3)
        assertEquals(0, gate.forceSaveOnce(emptyList()) { _, _ -> })
        assertTrue(gate.readyToExit())
    }
}
