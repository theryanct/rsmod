package org.rsmod.content.generic.food

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.stats.plugin.StatRegenScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid

/**
 * Wiki "Anglerfish": heals floor(x/10) + 2*floor(x/25) + 5*floor(x/93) + 2 at Hitpoints level x (3 at 10, 22 at 93-99),
 * and "may also heal above your maximum hitpoints up to the amount restored, with a maximum of 121 hitpoints" at 99; not
 * in the Wilderness. Wiki "Hitpoints": boosted hitpoints "decay at a rate of one per minute". Eaten by the inventory op.
 */
class AnglerfishHealTest {
    @Test
    fun GameTestState.`heals by the hitpoints level`() =
        runGameTest(Eating::class) {
            for ((level, heal) in listOf(10 to 3, 25 to 6, 92 to 17, 93 to 22, 99 to 22)) {
                player.setBaseLevel(stats.hitpoints, level)
                player.setCurrentLevel(stats.hitpoints, 1)
                eat("anglerfish")
                assertEquals(1 + heal, player.hitpoints) { "an anglerfish at Hitpoints $level" }
            }
        }

    @Test
    fun GameTestState.`overheals to 121 at 99, no further`() =
        runGameTest(Eating::class) {
            player.setBaseLevel(stats.hitpoints, 99)
            player.setCurrentLevel(stats.hitpoints, 99)
            eat("anglerfish")
            assertEquals(121, player.hitpoints) { "first anglerfish at full health" }
            eat("anglerfish")
            assertEquals(121, player.hitpoints) { "second anglerfish above the maximum" }
        }

    @Test
    fun GameTestState.`no overheal in the Wilderness`() =
        runGameTest(Eating::class) {
            player.teleport(WILDERNESS)
            player.setBaseLevel(stats.hitpoints, 99)
            player.setCurrentLevel(stats.hitpoints, 90)
            eat("anglerfish")
            assertEquals(99, player.hitpoints) { "an anglerfish in the Wilderness at 90 of 99" }
        }

    @Test
    fun GameTestState.`a shark above the maximum is eaten and heals nothing`() =
        runGameTest(Eating::class) {
            player.setBaseLevel(stats.hitpoints, 99)
            player.setCurrentLevel(stats.hitpoints, 121)
            // eat() checks the shark is gone. Before, statHeal threw here (coerceIn on an empty range); the test that fails
            // without the fix is StatOperationsTest's, which calls statHeal itself.
            eat("shark")
            assertEquals(121, player.hitpoints) { "a shark at 121 of 99" }
        }

    @Test
    fun GameTestState.`an overheal falls back one a minute`() =
        runGameTest(Eating::class, StatRegenScript::class) {
            player.setBaseLevel(stats.hitpoints, 99)
            player.setCurrentLevel(stats.hitpoints, 99)
            relog()
            eat("anglerfish")
            assertEquals(121, player.hitpoints) { "overheal" }
            advance(ticks = constants.stat_boost_restore_interval)
            assertEquals(120, player.hitpoints) { "a minute later" }
            advance(ticks = constants.stat_boost_restore_interval)
            assertEquals(119, player.hitpoints) { "two minutes later" }
        }

    @Test
    fun GameTestState.`the decay stops at the maximum, never below`() =
        runGameTest(StatRegenScript::class) {
            player.setBaseLevel(stats.hitpoints, 99)
            player.setCurrentLevel(stats.hitpoints, 101)
            relog()
            advance(ticks = constants.stat_boost_restore_interval - 1)
            assertEquals(101, player.hitpoints) { "before the first minute" }
            advance(ticks = 1)
            assertEquals(100, player.hitpoints) { "one minute" }
            advance(ticks = constants.stat_boost_restore_interval)
            assertEquals(99, player.hitpoints) { "two minutes: at the maximum" }
            advance(ticks = constants.stat_boost_restore_interval * 3)
            assertEquals(99, player.hitpoints) { "five minutes: still the maximum" }
        }

    private fun GameTestScope.eat(name: String) {
        val fish = objTypes.values.first { it.internalName == name }
        val op = fish.iop.indexOfFirst { it.equals("Eat", ignoreCase = true) } + 1
        assertTrue(op > 0) { "$name has no Eat op: ${fish.iop.toList()}" }
        player.inv[0] = InvObj(fish)
        // Eating refuses while the player's clock is below 0, as it is before the first tick.
        advance(ticks = 1)
        player.withProtectedAccess {
            when (op) {
                1 -> opHeld1(0)
                2 -> opHeld2(0)
                3 -> opHeld3(0)
                4 -> opHeld4(0)
                else -> opHeld5(0)
            }
        }
        // Past the 3-tick eat delay before the next bite.
        advance(ticks = 3)
        assertEquals(null, player.inv[0]) { "the $name wasn't eaten" }
    }

    private companion object {
        /** Level 11 Wilderness, north of Edgeville. */
        val WILDERNESS = CoordGrid(3100, 3600, 0)
    }
}
