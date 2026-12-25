package org.rsmod.content.generic.food

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [FoodRules] against the Wiki pages' own tables and ranges. A unit test (src/test): FoodRules and FoodData are internal.
 * Each case fails without the rules: food.tsv alone gives the lowest heal at every level.
 */
class FoodRulesTest {
    private val low: (Int, Int) -> Int = { lo, _ -> lo }
    private val high: (Int, Int) -> Int = { _, hi -> hi }

    private fun heal(obj: String, x: Int, roll: (Int, Int) -> Int = low): Int =
        FoodRules.eaten(obj, tsv(obj), x, roll).heal

    private fun tsv(obj: String): Int = FoodData.foods.single { it.obj == obj }.heal

    @Test
    fun `watermelon slice heals 5 percent plus 1, by the Wiki's table`() {
        // Wiki "Watermelon slice": <=19 = 1, 20-39 = 2, 40-59 = 3, 60-79 = 4, 80-99 = 5.
        for ((x, want) in listOf(10 to 1, 19 to 1, 20 to 2, 39 to 2, 40 to 3, 60 to 4, 79 to 4, 80 to 5, 99 to 5)) {
            assertEquals(want, heal("watermelon_slice", x)) { "a slice at Hitpoints $x" }
        }
    }

    @Test
    fun `strawberry heals 1 plus 6 percent, by the Wiki's table`() {
        // Wiki "Strawberry": <=16 = 1, 17-33 = 2, 34-50 = 3, 51-66 = 4, 67-83 = 5, 84-99 = 6.
        for ((x, want) in listOf(16 to 1, 17 to 2, 33 to 2, 34 to 3, 50 to 3, 51 to 4, 66 to 4, 67 to 5, 83 to 5, 84 to 6, 99 to 6)) {
            assertEquals(want, heal("strawberry", x)) { "a strawberry at Hitpoints $x" }
        }
    }

    @Test
    fun `cooked sweetcorn heals 1 plus 10 percent rounded down`() {
        for ((x, want) in listOf(9 to 1, 10 to 2, 55 to 6, 99 to 10)) {
            assertEquals(want, heal("sweetcorn_cooked", x)) { "sweetcorn at Hitpoints $x" }
        }
    }

    @Test
    fun `the random heals roll their whole range`() {
        for ((obj, range) in listOf("cave_eel" to 8..12, "tbw_spider_on_stick_cooked" to 7..10, "tbw_spider_on_shaft_cooked" to 7..10, "trail_sweets" to 1..3)) {
            assertEquals(range.first, heal(obj, 99, low)) { "$obj's lowest" }
            assertEquals(range.last, heal(obj, 99, high)) { "$obj's highest" }
        }
    }

    @Test
    fun `purple sweets give 10 percent run energy`() {
        assertEquals(10, FoodRules.eaten("trail_sweets", tsv("trail_sweets"), 50, low).energyPercent)
    }

    @Test
    fun `a kebab's 32 outcomes are the Wiki's`() {
        val x = 99
        val all = (0..31).map { FoodRules.kebab(it, x) }
        // 1: melee +2 and 7 + 24%; 8: 6 + 14%; 20: 3 + 7%; 1: nothing; 1: a skill -3; 1: melee -3 and a skill -4.
        assertEquals(1, all.count { it.melee == 2 && it.heal == 7 + 23 })
        assertEquals(8, all.count { it.melee == 0 && it.drainRandom == 0 && it.heal == 6 + 13 })
        assertEquals(20, all.count { it.melee == 0 && it.drainRandom == 0 && it.heal == 3 + 6 })
        assertEquals(1, all.count { it.heal == 0 && it.melee == 0 && it.drainRandom == 0 })
        assertEquals(1, all.count { it.heal == 0 && it.melee == 0 && it.drainRandom == 3 })
        assertEquals(1, all.count { it.heal == 0 && it.melee == -3 && it.drainRandom == 4 })
    }

    @Test
    fun `a super kebab heals 3 plus 7 percent 20 times in 32, else nothing or a drain`() {
        val all = (0..31).map { FoodRules.superKebab(it, 99) }
        assertEquals(20, all.count { it.heal == 3 + 6 })
        assertEquals(11, all.count { it.heal == 0 && it.drainRandom == 0 })
        assertEquals(1, all.count { it.heal == 0 && it.drainRandom == 3 })
    }

    @Test
    fun `every ruled food is a food tsv row, and the rest keep their number`() {
        val objs = FoodData.foods.map { it.obj }.toSet()
        assertTrue(FoodRules.objs.all { it in objs }) { "not in food.tsv: ${FoodRules.objs - objs}" }
        assertEquals(tsv("shark"), heal("shark", 99, high))
    }
}
