package org.rsmod.content.generic.food

/** Rows of `food.tsv` (generated from the OSRS Wiki by tools/skills/food_to_tsv.py). */
internal object FoodData {
    class Food(
        val obj: String,
        val heal: Int,
        val drink: Boolean,
        /** The obj left in the slot after this bite (next bite or empty dish), if any. */
        val next: String?,
        /** Combo food (karambwan): its own eat delay, so it can follow normal food in a tick. */
        val combo: Boolean,
    )

    /**
     * Foods whose heal scales with the eater's Hitpoints level and may overheal, by obj. food.tsv's number for these is
     * the importer's misreading of the Wiki's formula (it keeps the first number of the cell): this wins over it.
     * Wiki "Anglerfish": heals floor(x/10) + 2*floor(x/25) + 5*floor(x/93) + 2, x = Hitpoints level (22 at 93-99), and
     * "may also heal above your maximum hitpoints up to the amount restored, with a maximum of 121 hitpoints" at 99;
     * not "if the player is in combat in a PvP area" (Eating refuses it in the whole Wilderness: an estimate).
     */
    val scaled: Map<String, (Int) -> Int> = mapOf("anglerfish" to { x -> x / 10 + 2 * (x / 25) + 5 * (x / 93) + 2 })

    /** What [food] heals a player of Hitpoints level [hitpointsLevel]. */
    fun heal(food: Food, hitpointsLevel: Int): Int = scaled[food.obj]?.invoke(hitpointsLevel) ?: food.heal

    /** `true` if [food] may heal above the maximum, by what it heals (outside the Wilderness). */
    fun overheals(food: Food): Boolean = food.obj in scaled

    val foods: List<Food> by lazy {
        val input =
            checkNotNull(FoodData::class.java.getResourceAsStream("food.tsv")) {
                "food.tsv not found"
            }
        input.bufferedReader().use { it.readLines() }
            .filter { it.startsWith("food\t") }
            .map { line ->
                val p = line.split('\t')
                Food(
                    obj = p[1],
                    heal = p[2].toInt(),
                    drink = p[3] == "drink",
                    next = p[4].takeIf { it != "-" },
                    combo = p[5] == "1",
                )
            }
    }
}
