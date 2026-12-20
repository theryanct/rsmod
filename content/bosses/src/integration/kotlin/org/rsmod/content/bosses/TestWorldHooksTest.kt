package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.PrayerRepository
import org.rsmod.game.hook.StartupHooks

/**
 * Every test world gets the start-up hooks of its own scripts and of no other world
 * ([StartupHooks]); a test on the booted test server still gets the booted ones afterwards.
 * Kept hooks answered for worlds that were gone and held all of them in memory (rsmod-backlog#1348).
 */
@Execution(ExecutionMode.SAME_THREAD)
class TestWorldHooksTest {
    @Test
    fun GameTestState.`each world has only its own hooks and the booted server gets its own back`() {
        var booted = 0
        runAdvancedGameTest { booted = StartupHooks.snapshotAll().size }
        assertTrue(booted > TOOLKIT_HOOKS) { "the booted server has $booted hooks: the check means nothing" }
        for (world in 1..2) {
            runInjectedGameTest(PrayerRepository::class, Prayers, BossToolkitScript::class) {
                assertEquals(TOOLKIT_HOOKS, StartupHooks.snapshotAll().size, "hooks in world $world")
            }
        }
        runGameTest { assertEquals(0, StartupHooks.snapshotAll().size, "a world without scripts has none") }
        runAdvancedGameTest {
            assertEquals(booted, StartupHooks.snapshotAll().size, "the booted hooks were not put back")
        }
    }

    private object Prayers : AbstractModule() {
        override fun configure() {
            install(PrayerModule())
        }
    }

    private companion object {
        /** BossToolkitScript adds one to NpcDropRolls and one to NpcDropReach. */
        const val TOOLKIT_HOOKS = 2
    }
}
