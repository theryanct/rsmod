package org.rsmod.content.skills.thieving

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.THIEVING_NEVER_FAIL
import org.rsmod.api.player.features.setThievingSuccessTenths
import org.rsmod.api.player.features.thievingChance
import org.rsmod.api.player.stat.statRandom
import org.rsmod.api.random.DefaultGameRandom
import org.rsmod.api.testing.GameTestState

/**
 * Ryan: "Thieving success" multiplier (::features). 1x is unchanged; never-fail always succeeds;
 * the chance is capped at 100%; every statRandom(thieving) roll uses it (ThievingHooks and
 * pickpocketing go through the same thievingChance).
 */
class ThievingSuccessTest {
    @Test
    fun GameTestState.`1x keeps the chance and level-1 rolls mostly fail`() = runGameTest {
        player.setThievingSuccessTenths(null)
        assertEquals(0.25, player.thievingChance(0.25), 1e-9)
        player.stats[stats.thieving] = 1
        val random = DefaultGameRandom(seed = SEED)
        val wins = (1..ROLLS).count { player.statRandom(random, stats.thieving, LOW, HIGH, 0) }
        assertTrue(wins < ROLLS / 4) { "1x level 1 won $wins of $ROLLS at a ~1% chance" }
    }

    @Test
    fun GameTestState.`never fail always succeeds`() = runGameTest {
        player.setThievingSuccessTenths(THIEVING_NEVER_FAIL)
        player.stats[stats.thieving] = 1
        assertEquals(1.0, player.thievingChance(0.01), 1e-9)
        val random = DefaultGameRandom(seed = SEED)
        val wins = (1..ROLLS).count { player.statRandom(random, stats.thieving, LOW, HIGH, 0) }
        assertEquals(ROLLS, wins, "never fail lost a roll")
    }

    @Test
    fun GameTestState.`multipliers scale and cap at 100 percent`() = runGameTest {
        player.setThievingSuccessTenths(15)
        assertEquals(0.75, player.thievingChance(0.5), 1e-9)
        player.setThievingSuccessTenths(50)
        assertEquals(1.0, player.thievingChance(0.5), 1e-9)
    }

    private companion object {
        /** A ~1% chance at level 1 (out of 256). */
        const val LOW = 2
        const val HIGH = 3
        const val ROLLS = 100
        const val SEED = 20261129L
    }
}
