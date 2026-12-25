package org.rsmod.content.generic.food

/**
 * Foods whose heal is not one fixed number, by `food.tsv` obj. food.tsv holds each one's lowest heal (the importer keeps
 * the Wiki cell's first number and logs the row as `rule`); what is here wins over it. x = the eater's Hitpoints level.
 * Percentages are rounded down (the Wiki's "rounded down" for sweetcorn, its table for watermelon, the floors of the
 * kebab's average-healing formula), but for the strawberry, whose table only fits 6% rounded up.
 *
 * - Watermelon slice: "5% + 1 of the player's maximum hitpoints" (1 at 1-19 ... 5 at 80-99).
 * - Strawberry: "1 + 6% of maximum Hitpoints"; its table (1 at 1-16, 2 at 17-33, 3 at 34-50 ... 6 at 84-99) is 6% of
 *   the level rounded up, at least 1.
 * - Cooked sweetcorn: "1+10% of total hitpoints, rounded down" (Food/All food).
 * - Cave eel: "restores 8 to 12 Hitpoints".
 * - Spider on stick, spider on shaft: "heals a random amount of health between 7 and 10".
 * - Purple sweets: "restoring 1-3 Hitpoints and 10% run energy per sweets eaten".
 * - Kebab (Effects, out of 32): 1 heals 7 + 24% and raises Attack, Strength and Defence by 2; 8 heal 6 + 14%; 20 heal
 *   3 + 7%; 1 does nothing; 1 drains a random skill (not Hitpoints) by 3; 1 drains Attack, Strength and Defence by 3
 *   and a random skill by 4.
 * - Super kebab (Effects, out of 32): 20 heal 3 + 7%; 11 do nothing; 1 drains a random skill (not Hitpoints) by 3.
 *
 * Gaps: the Wiki gives no message for a kebab's effects (the plain eat lines are said); purple sweets' "cannot be used"
 * places (the Doom of Mokhaiotl, the Fortis Colosseum, the Inferno) aren't refused.
 */
internal object FoodRules {
    /** What one bite does beyond food.tsv: [heal] hitpoints, [melee] to Attack/Strength/Defence (+ boost, - drain). */
    class Eaten(val heal: Int, val melee: Int = 0, val drainRandom: Int = 0, val energyPercent: Int = 0)

    private val scaled: Map<String, (Int) -> Int> =
        mapOf(
            "watermelon_slice" to { x -> x * 5 / 100 + 1 },
            // The table's edges (50 heals 3, 51 heals 4) are 6% rounded up, not 1 + 6% rounded down (4 at 50).
            "strawberry" to { x -> maxOf(1, (x * 6 + 99) / 100) },
            "sweetcorn_cooked" to { x -> 1 + x * 10 / 100 },
        )

    private val ranges: Map<String, IntRange> =
        mapOf(
            "cave_eel" to 8..12,
            "tbw_spider_on_stick_cooked" to 7..10,
            "tbw_spider_on_shaft_cooked" to 7..10,
            "trail_sweets" to 1..3,
        )

    /** Purple sweets: 10% run energy. */
    private val energy: Map<String, Int> = mapOf("trail_sweets" to 10)

    /** Every obj with a rule here (the importer's `rule` rows must all be in it). */
    val objs: Set<String> = scaled.keys + ranges.keys + setOf(KEBAB, SUPER_KEBAB)

    /**
     * One bite of [obj] (food.tsv says [tsvHeal]) by a player of Hitpoints level [x]. [roll] is (lo, hi) inclusive: the
     * game's random.
     */
    fun eaten(obj: String, tsvHeal: Int, x: Int, roll: (Int, Int) -> Int): Eaten {
        scaled[obj]?.let { return Eaten(it(x)) }
        ranges[obj]?.let { return Eaten(roll(it.first, it.last), energyPercent = energy[obj] ?: 0) }
        return when (obj) {
            KEBAB -> kebab(roll(0, 31), x)
            SUPER_KEBAB -> superKebab(roll(0, 31), x)
            else -> Eaten(tsvHeal)
        }
    }

    /** Wiki "Kebab" Effects, [r] out of 0..31. */
    fun kebab(r: Int, x: Int): Eaten =
        when (r) {
            0 -> Eaten(7 + x * 24 / 100, melee = 2)
            in 1..8 -> Eaten(6 + x * 14 / 100)
            in 9..28 -> Eaten(3 + x * 7 / 100)
            29 -> Eaten(0)
            30 -> Eaten(0, drainRandom = 3)
            else -> Eaten(0, melee = -3, drainRandom = 4)
        }

    /** Wiki "Super kebab" Effects, [r] out of 0..31. */
    fun superKebab(r: Int, x: Int): Eaten =
        when (r) {
            in 0..19 -> Eaten(3 + x * 7 / 100)
            in 20..30 -> Eaten(0)
            else -> Eaten(0, drainRandom = 3)
        }

    const val KEBAB = "kebab"
    const val SUPER_KEBAB = "super_kebab"
}
