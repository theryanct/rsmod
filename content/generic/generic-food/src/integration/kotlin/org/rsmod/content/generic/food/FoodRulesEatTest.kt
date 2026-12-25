package org.rsmod.content.generic.food

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.inv.InvObj

/**
 * The foods of #1543 eaten by the inventory's Eat click, with every live Eating rule: what each heals and does
 * (FoodRules, by the Wiki pages "Sweetcorn" / Food/All food, "Purple sweets", "Kebab", "Super kebab"). Before FoodRules,
 * each healed its food.tsv number whatever the level: sweetcorn 1, purple sweets nothing (no row), a kebab 3.
 */
class FoodRulesEatTest {
    @Test
    fun GameTestState.`cooked sweetcorn heals 1 plus 10 percent of the level`() =
        runGameTest(Eating::class) {
            for ((level, heal) in listOf(9 to 1, 55 to 6, 99 to 10)) {
                player.setBaseLevel(stats.hitpoints, level)
                player.setCurrentLevel(stats.hitpoints, 1)
                eat("sweetcorn_cooked")
                assertEquals(1 + heal, player.hitpoints) { "sweetcorn at Hitpoints $level" }
            }
        }

    @Test
    fun GameTestState.`purple sweets heal 1 to 3 and give 10 percent run energy`() =
        runGameTest(Eating::class) {
            player.setBaseLevel(stats.hitpoints, 99)
            val seen = HashSet<Int>()
            repeat(SWEETS) {
                player.setCurrentLevel(stats.hitpoints, 10)
                player.runEnergy = 0
                eat("trail_sweets")
                val heal = player.hitpoints - 10
                assertTrue(heal in 1..3) { "purple sweets healed $heal" }
                seen += heal
                assertEquals(constants.run_max_energy / 10, player.runEnergy) { "run energy after purple sweets" }
            }
            assertTrue(seen.size > 1) { "$SWEETS purple sweets always healed $seen" }
        }

    @Test
    fun GameTestState.`a kebab heals one of its four amounts, or drains`() =
        runGameTest(Eating::class) {
            val level = 99
            player.setBaseLevel(stats.hitpoints, level)
            // Wiki "Kebab": 7 + 24%, 6 + 14%, 3 + 7% (rounded down), or nothing.
            val heals = setOf(0, 7 + level * 24 / 100, 6 + level * 14 / 100, 3 + level * 7 / 100)
            val seen = HashSet<Int>()
            repeat(KEBABS) {
                player.setCurrentLevel(stats.hitpoints, 10)
                eat("kebab")
                val heal = player.hitpoints - 10
                assertTrue(heal in heals) { "a kebab healed $heal, not one of $heals" }
                seen += heal
            }
            // 20 of 32 heal 3 + 7%, 8 of 32 heal 6 + 14%: both show in this many.
            assertTrue(3 + level * 7 / 100 in seen && 6 + level * 14 / 100 in seen) { "$KEBABS kebabs healed only $seen" }
        }

    private fun GameTestScope.eat(name: String) {
        val food = objTypes.values.first { it.internalName == name }
        val op = food.iop.indexOfFirst { it.equals("Eat", ignoreCase = true) } + 1
        assertTrue(op > 0) { "$name has no Eat op: ${food.iop.toList()}" }
        player.inv[0] = InvObj(food)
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
        const val SWEETS = 12
        const val KEBABS = 40
    }
}
