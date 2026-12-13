package org.rsmod.content.skills.agility

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.api.testing.GameTestState

/**
 * Every GameTestScope world clears the process-wide op interceptors, but the advanced tests (e.g.
 * [ShortcutBindingsTest], which counts a door / ladder fallback as a binding) read the booted test
 * server, whose interceptors registered once at boot: they must see those whatever ran before.
 */
class BootedInterceptorsTest {
    @Test
    fun GameTestState.`an advanced test sees the booted interceptors after another world cleared them`() {
        var booted = 0
        runAdvancedGameTest { booted = OpInterceptors.snapshot().size }
        assertTrue(booted > 0) { "the booted server registered no interceptors: the check means nothing" }
        runGameTest { assertEquals(0, OpInterceptors.snapshot().size, "a new world starts with none") }
        runAdvancedGameTest {
            assertEquals(booted, OpInterceptors.snapshot().size, "the booted interceptors were not put back")
        }
    }
}
