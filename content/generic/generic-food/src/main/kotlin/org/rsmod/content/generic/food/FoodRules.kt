package org.rsmod.content.generic.food

/**
 * Foods whose heal is not one fixed number, by `food.tsv` obj. food.tsv holds each one's lowest heal (the importer keeps
 * the Wiki cell's first number); what is here wins over it. x = the eater's Hitpoints level.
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
 * - Varlamorian kebab (Effects, "~3/32, ~8/32, ~20/32, ~1/32": taken as exactly 3, 8, 20 and 1 of 32): the kebab's
 *   three heals and the boost, never a drain.
 * - Frog spawn 3 to 6, thin snail meat 5 to 7, lean 5 to 8, fat 7 to 9, cooked slimy eel 6 to 10 (each page: "restores
 *   N to M Hitpoints").
 * - Every kebab message is the Effects table's own. A drained stat never goes under 2, and one at 2 or less is not
 *   drained: "Does not drain the stat under level 2. Only the first message is displayed if the random stat is level 2
 *   or less" (Kebab, footnote).
 *
 * Gaps: purple sweets' "cannot be used" places (the Doom of Mokhaiotl, the Fortis Colosseum, the Inferno) aren't refused
 * (rsmod-backlog#1545); a bad ugthanki kebab "sometimes heals for 9", no rate given, so it heals nothing (food.tsv 0).
 */
internal object FoodRules {
    /**
     * What one bite does beyond food.tsv: [heal] hitpoints, [melee] to Attack/Strength/Defence (+ boost, - drain), a
     * random skill drained by [drainRandom], [energyPercent] run energy. Messages: [eatText] instead of "You eat the
     * ...", then [say] (none: the plain "It heals some health." when it healed); [ill] only when the random drain lands.
     * [fullSay] instead of [say] when nothing was healed (eaten at full Hitpoints).
     */
    class Eaten(
        val heal: Int,
        val melee: Int = 0,
        val drainRandom: Int = 0,
        val energyPercent: Int = 0,
        val eatText: String? = null,
        val say: List<String> = emptyList(),
        val ill: List<String> = emptyList(),
        val fullSay: String? = null,
    )

    /** A stat at [level] after a kebab drains it by [by]: never under 2, and one at 2 or less is left alone. */
    fun drained(level: Int, by: Int): Int = if (level <= 2) level else maxOf(2, level - by)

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
            "giant_frogspawn" to 3..6,
            "snail_corpse_cooked1" to 5..7,
            "snail_corpse_cooked2" to 5..8,
            "snail_corpse_cooked3" to 7..9,
            "mort_slimey_eel_cooked" to 6..10,
        )

    /** Purple sweets: 10% run energy. */
    private val energy: Map<String, Int> = mapOf("trail_sweets" to 10)

    /** Every obj with a rule here. */
    val objs: Set<String> = scaled.keys + ranges.keys + setOf(KEBAB, SUPER_KEBAB, VARLAMORIAN_KEBAB)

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
            VARLAMORIAN_KEBAB -> varlamorianKebab(roll(0, 31), x)
            else -> Eaten(tsvHeal)
        }
    }

    /** Wiki "Kebab" Effects, [r] out of 0..31. */
    fun kebab(r: Int, x: Int): Eaten =
        when (r) {
            0 -> Eaten(7 + x * 24 / 100, melee = 2, say = listOf(AMAZING))
            in 1..8 -> Eaten(6 + x * 14 / 100, say = listOf(GOOD))
            in 9..28 -> Eaten(3 + x * 7 / 100)
            29 -> Eaten(0, say = listOf("That kebab didn't seem to do a lot."))
            30 -> Eaten(0, drainRandom = 3, ill = listOf(DODGY, DAMAGED))
            else ->
                Eaten(
                    0,
                    melee = -3,
                    drainRandom = 4,
                    ill =
                        listOf(
                            "That tasted very dodgy. You feel very ill.",
                            "Eating the kebab has done damage to some of your stats.",
                        ),
                )
        }

    /** Wiki "Super kebab" Effects, [r] out of 0..31. */
    fun superKebab(r: Int, x: Int): Eaten =
        when (r) {
            in 0..19 -> Eaten(3 + x * 7 / 100, eatText = EXTRA_HOT)
            in 20..30 -> Eaten(0, eatText = EXTRA_HOT)
            else -> Eaten(0, drainRandom = 3, eatText = EXTRA_HOT, ill = listOf(DODGY, DAMAGED))
        }

    /**
     * Wiki "Varlamorian kebab" Effects, [r] out of 0..31 (3, 8, 20, 1). At full Hitpoints a heal says "It doesn't seem to
     * do a lot." instead.
     */
    fun varlamorianKebab(r: Int, x: Int): Eaten =
        when (r) {
            in 0..2 -> Eaten(7 + x * 24 / 100, melee = 2, eatText = EAT_KEBAB, say = listOf(AMAZING))
            in 3..10 -> Eaten(6 + x * 14 / 100, eatText = EAT_KEBAB, say = listOf(GOOD), fullSay = NOT_A_LOT)
            in 11..30 -> Eaten(3 + x * 7 / 100, eatText = EAT_KEBAB, fullSay = NOT_A_LOT)
            else -> Eaten(0, eatText = EAT_KEBAB, say = listOf(NOT_A_LOT))
        }

    const val KEBAB = "kebab"
    const val SUPER_KEBAB = "super_kebab"
    const val VARLAMORIAN_KEBAB = "varlamorian_kebab"
    const val EAT_KEBAB = "You eat the kebab."
    const val EXTRA_HOT = "You eat the extra-hot kebab."
    const val AMAZING = "Wow, that was an amazing kebab! You feel really invigorated."
    const val GOOD = "That was a good kebab. You feel a lot better."
    const val DODGY = "That tasted a bit dodgy. You feel a bit ill."
    /** `%s`: the drained skill's name. */
    const val DAMAGED = "Eating the kebab has damaged your %s stat."
    const val NOT_A_LOT = "It doesn't seem to do a lot."
}
