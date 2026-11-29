package org.rsmod.content.other.pets

import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varp.VarpReferences

/**
 * Kitten care state (OSRS Wiki "Kitten", ~/code/wiki-cache/Kitten.wiki), packed into one saved
 * varp ([KittenVarps.state]). Every field counts up from 0, so an unset varp is a fresh kitten.
 * The care timer fires every [TICK] (30 s) while a kitten follows its owner:
 * - growth: +1 per 150 ticks out (every [GROWTH_FIRES] fires); a cat at [GROWN] (3 hours). The
 *   sub-cycle is not saved (Wiki: logging resets back to the start of a 90 second cycle).
 * - hunger: fires since fed; hungry at 24 min, very hungry 3 min later, runs away 3 min later.
 * - attention: fires since attention; wants attention at 25 min, lonely 7 min later, runs away
 *   7 min later. [credit] holds the extra time a ball of wool buys (51 min, not 25).
 */
object KittenCare {
    /** Care timer period: 50 ticks = 30 s, so every Wiki timing is a whole number of fires. */
    const val TICK = 50
    /** 150 ticks (90 s) per growth cycle. */
    const val GROWTH_FIRES = 3
    /** 120 growth cycles = 3 hours. */
    const val GROWN = 120

    const val HUNGRY = 48
    const val VERY_HUNGRY = 54
    const val HUNGER_RUN = 60
    /**
     * OSRS kittens run away when neglected. Off by default here (QoL, manager/Ryan 2026-11-29): the
     * warnings still show, but hunger/attention stop one step short of running away.
     */
    const val RUNS_AWAY = false

    const val ATTENTION = 50
    const val LONELY = 64
    const val ATTENTION_RUN = 78
    /** One stroke: 18 min until the next warning (attention = 25 - 18 min). */
    const val STROKED = 14
    /** A ball of wool: 51 min until the next warning = 25 min + this credit (26 min). */
    const val WOOL_CREDIT = 52

    private const val GROWTH_BITS = 7
    private const val HUNGER_SHIFT = 7
    private const val HUNGER_BITS = 7
    private const val ATTENTION_SHIFT = 14
    private const val ATTENTION_BITS = 7
    private const val CREDIT_SHIFT = 21
    private const val CREDIT_BITS = 6

    fun growth(state: Int): Int = state.bits(0, GROWTH_BITS)

    fun hunger(state: Int): Int = state.bits(HUNGER_SHIFT, HUNGER_BITS)

    fun attention(state: Int): Int = state.bits(ATTENTION_SHIFT, ATTENTION_BITS)

    fun credit(state: Int): Int = state.bits(CREDIT_SHIFT, CREDIT_BITS)

    fun pack(growth: Int, hunger: Int, attention: Int, credit: Int): Int =
        growth.field(0, GROWTH_BITS) or
            hunger.field(HUNGER_SHIFT, HUNGER_BITS) or
            attention.field(ATTENTION_SHIFT, ATTENTION_BITS) or
            credit.field(CREDIT_SHIFT, CREDIT_BITS)

    private fun Int.bits(shift: Int, count: Int): Int = (this ushr shift) and ((1 shl count) - 1)

    private fun Int.field(shift: Int, count: Int): Int =
        coerceIn(0, (1 shl count) - 1) shl shift

    /** Cache obj categories: 57 raw fish (no symbol name), 58 `fish` (cooked fish). */
    val FISH_CATEGORIES = setOf(57, 58)
}

/** Saved per character (skilling symbol range 65681). */
internal object KittenVarpBuilds : VarpBuilder() {
    init {
        build("pets_kitten")
    }
}

object KittenVarps : VarpReferences() {
    /** Packed [KittenCare] state of the player's kitten. */
    val state = find("pets_kitten")
}

internal object KittenTimers : TimerReferences() {
    /** Custom soft timer (65616, skilling range): kitten growth, hunger and attention. */
    val care = find("pets_kitten_tick")
}

internal object KittenObjs : ObjReferences() {
    val bucket_milk = find("bucket_milk")
    val bucket_empty = find("bucket_empty")
    val ball_of_wool = find("ball_of_wool")
}
