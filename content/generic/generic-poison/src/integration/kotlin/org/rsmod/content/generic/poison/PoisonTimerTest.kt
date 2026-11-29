package org.rsmod.content.generic.poison

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.api.player.poison.POISON_HIT_INTERVAL
import org.rsmod.api.player.poison.applyPoison
import org.rsmod.api.player.poison.curePoison
import org.rsmod.api.player.poison.poisonValue
import org.rsmod.api.testing.GameTestState

/**
 * Regression (2026-11-29): custom timer ids were truncated (toShort), so poison_tick (65701)
 * never fired and poison never counted down. Each period must tick the value down once, and a
 * cure must stop it.
 */
class PoisonTimerTest {
    @Test
    fun GameTestState.`poison counts down once per period and stops when cured`() =
        runGameTest(Poison::class) {
            check(player.applyPoison(4)) { "applyPoison refused" }
            val start = player.poisonValue
            assertEquals(20, start)

            advance(ticks = POISON_HIT_INTERVAL + 1)
            assertEquals(start - 1, player.poisonValue, "no poison tick after one period")
            advance(ticks = POISON_HIT_INTERVAL)
            assertEquals(start - 2, player.poisonValue, "no poison tick after two periods")

            player.curePoison()
            val cured = player.poisonValue
            advance(ticks = POISON_HIT_INTERVAL * 2)
            assertEquals(cured, player.poisonValue, "poison kept ticking after the cure")
        }
}
