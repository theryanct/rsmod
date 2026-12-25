package org.rsmod.content.generic.food

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.stat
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
            val gain = constants.run_max_energy / 10
            val seen = HashSet<Int>()
            repeat(SWEETS) {
                player.setCurrentLevel(stats.hitpoints, 10)
                player.runEnergy = 0
                eat("trail_sweets")
                val heal = player.hitpoints - 10
                assertTrue(heal in 1..3) { "purple sweets healed $heal" }
                seen += heal
                // eat() waits 1 tick before the click and 3 after, and standing regains 15 + Agility / 10 a tick on top
                // (run 51789124045: 1060 at Agility 1).
                assertTrue(player.runEnergy in gain..gain + 4 * (15 + 99 / 10)) { "run energy ${player.runEnergy}" }
            }
            assertTrue(seen.size > 1) { "$SWEETS purple sweets always healed $seen" }
        }

    @Test
    fun GameTestState.`a stack of purple sweets loses one a click`() =
        runGameTest(Eating::class) {
            player.setBaseLevel(stats.hitpoints, 99)
            player.setCurrentLevel(stats.hitpoints, 10)
            eat("trail_sweets", count = 3)
            assertEquals(2, player.inv[0]?.count) { "a stack of 3 after one click" }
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

    @Test
    fun GameTestState.`the amazing kebab raises melee by 2 through Eating`() =
        runGameTest(Eating::class) {
            player.setBaseLevel(stats.hitpoints, 99)
            player.setCurrentLevel(stats.hitpoints, 10)
            for (stat in listOf(stats.attack, stats.strength, stats.defence)) {
                player.setBaseLevel(stat, 50)
                player.setCurrentLevel(stat, 50)
            }
            // The Effects roll (0 of 0..31: the amazing kebab).
            // Wiki "Kebab", Effects.
            eat("kebab", says = listOf("Wow, that was an amazing kebab! You feel really invigorated.")) { random.next = 0 }
            for (stat in listOf(stats.attack, stats.strength, stats.defence)) {
                assertEquals(52, player.stat(stat)) { "$stat after the amazing kebab" }
            }
            assertEquals(10 + 7 + 99 * 24 / 100, player.hitpoints)
        }

    @Test
    fun GameTestState.`a dodgy kebab drains the random skill by 3 through Eating, not under 2`() =
        runGameTest(Eating::class) {
            player.setBaseLevel(stats.hitpoints, 99)
            player.setBaseLevel(stats.attack, 10)
            player.setCurrentLevel(stats.attack, 10)
            // The Effects roll (30: a random skill drained by 3), then the skill (0: Attack).
            val dodgy = listOf("That tasted a bit dodgy. You feel a bit ill.", "Eating the kebab has damaged your Attack stat.")
            eat("kebab", says = dodgy) {
                random.next = 30
                random.then = 0
            }
            assertEquals(7, player.stat(stats.attack)) { "Attack 10 after the dodgy kebab" }
            player.setBaseLevel(stats.attack, 2)
            player.setCurrentLevel(stats.attack, 2)
            eat("kebab") {
                random.next = 30
                random.then = 0
            }
            assertEquals(2, player.stat(stats.attack)) { "Attack 2 is not drained" }
        }

    /**
     * One Eat click on [name] (a stack of [count]) in slot 0; [pin] runs just before the click. Each of [says] must be
     * told by the click or on one of the 3 ticks after it: advance() clears the captured messages before each tick, so
     * they are looked for after the click and after every tick, not at the end.
     */
    private fun GameTestScope.eat(
        name: String,
        count: Int = 1,
        says: List<String> = emptyList(),
        pin: GameTestScope.() -> Unit = {},
    ) {
        val food = objTypes.values.first { it.internalName == name }
        val op = food.iop.indexOfFirst { it.equals("Eat", ignoreCase = true) } + 1
        assertTrue(op > 0) { "$name has no Eat op: ${food.iop.toList()}" }
        player.inv[0] = InvObj(food, count)
        // Eating refuses while the player's clock is below 0, as it is before the first tick.
        advance(ticks = 1)
        pin()
        player.withProtectedAccess {
            when (op) {
                1 -> opHeld1(0)
                2 -> opHeld2(0)
                3 -> opHeld3(0)
                4 -> opHeld4(0)
                else -> opHeld5(0)
            }
        }
        val told = HashSet<String>()
        fun look() = says.filterTo(told) { runCatching { assertMessageSent(it) }.isSuccess }
        look()
        // Past the 3-tick eat delay before the next bite.
        repeat(3) {
            advance(ticks = 1)
            look()
        }
        assertEquals(says.toSet(), told) { "the $name's messages" }
        if (count == 1) assertEquals(null, player.inv[0]) { "the $name wasn't eaten" }
    }

    private companion object {
        const val SWEETS = 12
        const val KEBABS = 40
    }
}
