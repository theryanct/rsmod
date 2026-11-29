package org.rsmod.content.skills.thieving

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.THIEVING_NEVER_FAIL
import org.rsmod.api.player.features.setThievingSuccessTenths
import org.rsmod.api.player.features.thievingChance
import org.rsmod.api.player.stat.statRandom
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.skills.thieving.ThievingHooks.thievingRoll

/**
 * Ryan: "Thieving success" multiplier (::features). 1x is unchanged; never-fail always succeeds;
 * the chance is capped at 100%; it applies to the shared ThievingHooks roll and to every
 * statRandom(thieving) roll other modules make.
 */
class ThievingSuccessTest {
    @Test
    fun GameTestState.`1x keeps the chance and the roll`() = runBasicGameTest {
        withPlayer {
            setThievingSuccessTenths(null)
            assertEquals(0.25, thievingChance(0.25), 1e-9)
            stats[stats.thieving] = 1
            random.next = 99 // randomDouble = 0.99: a 1x level-1 chance fails
            withProtectedAccess { assertFalse(thievingRoll(LOW, HIGH)) }
            random.next = 99
            assertFalse(statRandom(random, stats.thieving, LOW, HIGH, 0))
        }
    }

    @Test
    fun GameTestState.`never fail always succeeds`() = runBasicGameTest {
        withPlayer {
            setThievingSuccessTenths(THIEVING_NEVER_FAIL)
            stats[stats.thieving] = 1
            assertEquals(1.0, thievingChance(0.01), 1e-9)
            repeat(5) {
                random.next = 99
                withProtectedAccess { assertTrue(thievingRoll(LOW, HIGH)) }
                random.next = 99
                assertTrue(statRandom(random, stats.thieving, LOW, HIGH, 0))
            }
        }
    }

    @Test
    fun GameTestState.`multipliers scale and cap at 100 percent`() = runBasicGameTest {
        withPlayer {
            setThievingSuccessTenths(15)
            assertEquals(0.75, thievingChance(0.5), 1e-9)
            setThievingSuccessTenths(50)
            assertEquals(1.0, thievingChance(0.5), 1e-9)
        }
    }

    private companion object {
        /** Man/woman pickpocket chart (Wiki): 180/240. */
        const val LOW = 180
        const val HIGH = 240
    }
}
