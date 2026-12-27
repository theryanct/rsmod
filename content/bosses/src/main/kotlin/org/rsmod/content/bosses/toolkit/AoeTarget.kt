package org.rsmod.content.bosses.toolkit

import org.rsmod.map.CoordGrid

/**
 * `aoe_target`'s opt-in keys (the Deranged archaeologist's "Learn to Read!", Wiki "Deranged archaeologist/Strategies"),
 * each off by default; without them [BossDelayedSpecials] throws and lands as before:
 * - `distinct = true`: no two things on the same tile ("It is impossible for two books to target the same square").
 * - `edge_damage = [lo, hi]`: each thing on its own: its tile takes `damage`, the tiles within `radius` of it
 *   `edge_damage`, and the hits of several stack ("a maximum of 92 initial damage": 56 + 18 + 18). Without it, the
 *   tiles of all of them are one area and a player in it takes one `damage` hit.
 * - `split = { count, land_ticks }`: the first thing (the one on the player's tile) throws `count` more from where it
 *   landed, onto tiles within `spread` none of the first ones hit, landing `land_ticks` later ("This book will burst
 *   into two additional books which also explode on impact after another delay").
 * - `immune_damage = [lo, hi]`: a player immune to poison (antipoison, a serpentine helm) takes this instead of
 *   `damage` (Wiki "Adamant dragon": the poison bomb's 14-25 "can be reduced to 4-8 by being under the effect of any
 *   poison protection"). It poisons nobody.
 * - `lands_after_death = true`: they land even if he died meanwhile ("The attack will deal damage on impact even if
 *   the archaeologist dies before the books explode"). Without it nothing lands once he is dead (Vet'ion's lightning
 *   must not strike as his second form rises).
 */
public object AoeTarget {
    public const val DISTINCT: String = "distinct"
    public const val EDGE_DAMAGE: String = "edge_damage"
    public const val SPLIT: String = "split"
    public const val LANDS_AFTER_DEATH: String = "lands_after_death"
    public const val IMMUNE_DAMAGE: String = "immune_damage"
    public val KEYS: Set<String> = setOf(DISTINCT, EDGE_DAMAGE, SPLIT, LANDS_AFTER_DEATH, IMMUNE_DAMAGE)

    /**
     * `distinct` landings: [count] tiles, the first [from] itself when [onFrom], the rest picked among the tiles within
     * [spread] of it that aren't [from] or in [exclude], none twice. Fewer if there aren't enough such tiles.
     * [pick] (n) gives a number from 0 to n - 1.
     */
    public fun distinctLandings(
        from: CoordGrid,
        count: Int,
        spread: Int,
        onFrom: Boolean,
        exclude: Set<CoordGrid>,
        pick: (Int) -> Int,
    ): List<CoordGrid> {
        val out = ArrayList<CoordGrid>()
        if (onFrom && count > 0) out += from
        val candidates = ArrayList<CoordGrid>()
        for (dx in -spread..spread) for (dz in -spread..spread) {
            if (dx == 0 && dz == 0) continue
            val c = from.translate(dx, dz)
            if (c !in exclude) candidates += c
        }
        while (out.size < count && candidates.isNotEmpty()) out += candidates.removeAt(pick(candidates.size))
        return out
    }

    /**
     * With `edge_damage`: the [damage] or [edge] range of each landing in [landings] that [at] is within [radius] of
     * (Chebyshev, same level): [damage] on its own tile, [edge] around it. One entry per landing: they stack.
     */
    public fun edgeHits(at: CoordGrid, landings: List<CoordGrid>, radius: Int, damage: IntRange, edge: IntRange): List<IntRange> {
        val out = ArrayList<IntRange>()
        for (c in landings) {
            if (c.level != at.level) continue
            val d = c.chebyshevDistance(at)
            if (d == 0) out += damage else if (d <= radius) out += edge
        }
        return out
    }

    /** `split`'s count and land_ticks, or null without the key (or if it isn't that shape: the rules refuse it). */
    public fun split(params: Map<String, Any?>): Pair<Int, Int>? {
        val table = params[SPLIT] as? Map<*, *> ?: return null
        val count = (table["count"] as? Number)?.toInt() ?: return null
        val ticks = (table["land_ticks"] as? Number)?.toInt() ?: return null
        return count to ticks
    }

    /** What is wrong with these keys in an `aoe_target`'s [params]. */
    public fun problems(params: Map<String, Any?>): List<String> {
        val problems = ArrayList<String>()
        val spread = (params["spread"] as? Number)?.toInt() ?: 2
        val radius = (params["radius"] as? Number)?.toInt() ?: 1
        val count = (params["count"] as? Number)?.toInt() ?: 3
        if (DISTINCT in params && params[DISTINCT] !is Boolean) problems += "distinct is true or false"
        if (params[DISTINCT] == true && count > (2 * spread + 1) * (2 * spread + 1)) {
            problems += "distinct: count $count is more than the tiles within spread $spread"
        }
        if (EDGE_DAMAGE in params) {
            if (range(params[EDGE_DAMAGE]) == null) problems += "edge_damage is [lo, hi]"
            if (radius < 1) problems += "edge_damage needs a radius from 1: the tiles around each landing"
            if ("damage_percent" in params) problems += "edge_damage can't go with damage_percent"
        }
        if (SPLIT in params) {
            val table = params[SPLIT] as? Map<*, *>
            val more = (table?.get("count") as? Number)?.toInt() ?: 0
            val ticks = (table?.get("land_ticks") as? Number)?.toInt() ?: 0
            if (table == null || table.keys != setOf("count", "land_ticks") || more < 1 || ticks < 1) {
                problems += "split is { count, land_ticks }, each from 1"
            }
        }
        if (LANDS_AFTER_DEATH in params && params[LANDS_AFTER_DEATH] !is Boolean) problems += "lands_after_death is true or false"
        if (IMMUNE_DAMAGE in params) {
            if (range(params[IMMUNE_DAMAGE]) == null) problems += "immune_damage is [lo, hi]"
            if ("damage_percent" in params) problems += "immune_damage can't go with damage_percent"
        }
        return problems
    }

    /** `[lo, hi]` with 0 <= lo <= hi, or null. */
    public fun range(value: Any?): IntRange? {
        val ends = (value as? List<*>)?.map { (it as? Number)?.toInt() ?: return null } ?: return null
        return if (ends.size == 2 && ends[0] in 0..ends[1]) ends[0]..ends[1] else null
    }
}
