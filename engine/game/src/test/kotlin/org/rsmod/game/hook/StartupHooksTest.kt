package org.rsmod.game.hook

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** One test: [StartupHooks.clearAll] empties every list in the process, so two could disturb each other. */
class StartupHooksTest {
    @Test
    fun `clear empties every list and restore puts back what was there`() {
        val words = StartupHooks<String>()
        val numbers = StartupHooks<Int>()
        words += "booted 1"
        words += "booted 2"
        numbers += 7
        val booted = StartupHooks.snapshotAll()
        assertEquals(3, booted.size)

        StartupHooks.clearAll()
        assertEquals(0, StartupHooks.snapshotAll().size)
        words += "a test world's"
        val late = StartupHooks<String>()
        late += "a list made after the snapshot"
        assertEquals(listOf("a test world's"), words.toList())

        StartupHooks.restoreAll(booted)
        assertEquals(listOf("booted 1", "booted 2"), words.toList())
        assertEquals(listOf(7), numbers.toList())
        assertEquals(emptyList<String>(), late.toList())
    }
}
