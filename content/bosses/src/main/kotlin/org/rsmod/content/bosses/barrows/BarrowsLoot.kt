package org.rsmod.content.bosses.barrows

/**
 * The Barrows chest (OSRS Wiki "Chest (Barrows)", Reward mechanics):
 * - Rolls: 1 + brothers killed (max 7).
 * - Each roll first tries for a Barrows piece at 1/(450 - 58N) (N = brothers killed); the piece is
 *   picked at random from the killed brothers' sets, never the same piece twice in a chest.
 * - Otherwise a value in 1..R picks from the main table by reward-potential band, where
 *   R = min(sum of combat levels killed, 1000) + 2N (max 1012).
 * - Tertiary per roll: elite clue at 1/200, scaling to 1/29 with all six brothers (the Wiki gives
 *   only the two ends; linear in between is an estimate).
 *
 * Quantities: uniform in the Wiki's quantity range. The Wiki also notes a quantity scale with
 * reward potential inside each band (Mod Kieren's chart, not given as a formula); not modelled.
 * Not done: the hard Morytania diary's +50% runes.
 */
public object BarrowsLoot {
    public const val LEVEL_SUM_CAP: Int = 1000

    /** Clue scroll (elite), id 12073 (the drop-table elite clue). */
    public const val ELITE_CLUE: String = "trail_elite_emote_exp1"

    public fun rewardPotential(levelSum: Int, brothers: Int): Int =
        minOf(levelSum, LEVEL_SUM_CAP) + 2 * brothers

    /** 1/(450 - 58N): the per-roll chance of a Barrows piece, as the denominator. */
    public fun uniqueDenominator(brothers: Int): Int = 450 - 58 * brothers

    /** The main table: item, band end (inclusive), quantity range. Band starts at the previous end + 1. */
    public class Band(public val obj: String, public val end: Int, public val min: Int, public val max: Int)

    public val MAIN: List<Band> =
        listOf(
            Band("coins", 380, 2, 774),
            Band("mindrune", 505, 253, 336),
            Band("chaosrune", 630, 112, 139),
            Band("deathrune", 755, 70, 83),
            Band("bloodrune", 880, 37, 43),
            Band("barrows_karil_ammo", 1005, 35, 40), // bolt rack
            Band("keyhalf2", 1008, 1, 1), // loop half of key
            Band("keyhalf1", 1011, 1, 1), // tooth half of key
            Band("dragon_med_helm", 1012, 1, 1),
        )

    public fun pieces(brother: Brother): List<String> =
        listOf("head", "body", "legs", "weapon").map { "barrows_${brother.key}_$it" }

    /** The main-table item a value in 1..R lands on. */
    public fun band(value: Int): Band = MAIN.first { value <= it.end }

    /**
     * One chest. [random] (bound) returns 0 until bound - 1. Returns (obj internal name, count),
     * stacked per obj.
     */
    public fun roll(killed: List<Brother>, potential: Int, random: (Int) -> Int): List<Pair<String, Int>> {
        val n = killed.size
        val out = LinkedHashMap<String, Int>()
        val available = killed.flatMap(::pieces).toMutableList()
        repeat(1 + n) {
            if (available.isNotEmpty() && random(uniqueDenominator(n)) == 0) {
                out[available.removeAt(random(available.size))] = 1
            } else if (potential > 0) {
                val band = band(1 + random(minOf(potential, MAIN.last().end)))
                val count = band.min + random(band.max - band.min + 1)
                out[band.obj] = (out[band.obj] ?: 0) + count
            }
            val clue = 200 - (200 - 29) * n / 6
            if (random(clue) == 0) out[ELITE_CLUE] = (out[ELITE_CLUE] ?: 0) + 1
        }
        return out.toList()
    }
}
