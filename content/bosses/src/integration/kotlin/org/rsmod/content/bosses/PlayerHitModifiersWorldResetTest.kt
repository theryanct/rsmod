package org.rsmod.content.bosses

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.hit.modifier.PlayerHitModifiers
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript

/**
 * PlayerHitModifiers' list is process-wide: a modifier registered in one game-test world must not
 * outlive it. The boss engine's modifier looks the hit's npc up in its own world's npc list, so a
 * leftover one (BarrowsFightTimingTest's Dharok at 10% hitpoints) scaled the hits of whatever npc
 * had the same slot in a later world (VorkathFightTest saw about 2.5 times the damage).
 */
@Execution(ExecutionMode.SAME_THREAD)
class PlayerHitModifiersWorldResetTest {
    @Test
    fun GameTestState.`a modifier from an earlier test world is gone in the next one`() {
        runGameTest(BossToolkitScript::class, BossSpecEngineScript::class) {
            assertTrue(PlayerHitModifiers.snapshot().size > 0) {
                "the boss scripts registered no modifier: the check means nothing"
            }
        }
        runGameTest {
            assertEquals(0, PlayerHitModifiers.snapshot().size, "the earlier world's modifiers are still registered")
        }
    }

    @Test
    fun GameTestState.`the booted server's modifiers are put back after another world cleared them`() {
        var booted = 0
        runAdvancedGameTest { booted = PlayerHitModifiers.snapshot().size }
        assertTrue(booted > 0) { "the booted server registered no modifiers: the check means nothing" }
        runGameTest { assertEquals(0, PlayerHitModifiers.snapshot().size, "a new world starts with none") }
        runAdvancedGameTest {
            assertEquals(booted, PlayerHitModifiers.snapshot().size, "the booted modifiers were not put back")
        }
    }
}
