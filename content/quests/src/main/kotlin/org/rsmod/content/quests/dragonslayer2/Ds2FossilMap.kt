package org.rsmod.content.quests.dragonslayer2

import kotlin.random.Random

/**
 * The House on the Hill's map puzzle (interface `ds2_fossil_map`, cs2 `ds2_fossil_map_*`): a 6x6
 * grid whose child `n` is slot `n` (row `n / 6` = letter a..f, column `n % 6` + 1). Five slots hold
 * a piece stuck in place ("Check": 4, 17, 18, 20, 30); the other 31 each hold a piece (1..31, a
 * model of enum_1828) at an angle (0..3, quarter turns). Rotate-right adds 1, Rotate-left 3; a
 * drag swaps two free slots' piece and angle. Solved: free slot `FREE[i]` holds piece `i + 1` at
 * angle 0 (enum_1829; Quest Helper's MapPuzzle agrees).
 *
 * The layout lives in temp varps the skill menus share (`xbows_int`, `skill_int1/2`,
 * `skill_obj1/2`), so the server keeps it and writes all of it each time the puzzle opens.
 */
public object Ds2FossilMap {
    public const val SLOTS: Int = 36

    public val STUCK: Set<Int> = setOf(4, 17, 18, 20, 30)

    /** The free slots in order: [FREE]`[i]` takes piece `i + 1`. */
    public val FREE: List<Int> = (0 until SLOTS).filter { it !in STUCK }

    /** Test hook: the starting layout instead of a shuffle (reset it after each test). */
    @Volatile public var testLayout: Layout? = null

    /** The varbit name suffix of [slot]: `a1`..`f6`. */
    public fun slotName(slot: Int): String = "${'a' + slot / 6}${slot % 6 + 1}"

    public class Layout(public val pieces: IntArray, public val angles: IntArray) {
        init {
            require(pieces.size == SLOTS && angles.size == SLOTS)
        }

        public fun copy(): Layout = Layout(pieces.copyOf(), angles.copyOf())

        public fun isSolved(): Boolean =
            FREE.withIndex().all { (i, slot) -> pieces[slot] == i + 1 && angles[slot] == 0 }

        /** cs2 ds2_fossil_map_rotate: op 1 turns right (+1), op 2 left (+3). */
        public fun rotate(slot: Int, op: Int): Boolean {
            if (slot !in FREE) return false
            val turn =
                when (op) {
                    1 -> 1
                    2 -> 3
                    else -> return false
                }
            angles[slot] = (angles[slot] + turn) % 4
            return true
        }

        /** cs2 ds2_fossil_map_swap: both slots must hold a piece (a stuck slot reads 0). */
        public fun swap(from: Int, to: Int): Boolean {
            if (from !in FREE || to !in FREE || from == to) return false
            val piece = pieces[from]
            val angle = angles[from]
            pieces[from] = pieces[to]
            angles[from] = angles[to]
            pieces[to] = piece
            angles[to] = angle
            return true
        }
    }

    public fun solved(): Layout {
        val pieces = IntArray(SLOTS)
        for ((i, slot) in FREE.withIndex()) pieces[slot] = i + 1
        return Layout(pieces, IntArray(SLOTS))
    }

    /** A random layout that isn't already solved. */
    public fun shuffled(random: Random = Random.Default): Layout {
        while (true) {
            val order = (1..FREE.size).shuffled(random)
            val pieces = IntArray(SLOTS)
            val angles = IntArray(SLOTS)
            for ((i, slot) in FREE.withIndex()) {
                pieces[slot] = order[i]
                angles[slot] = random.nextInt(4)
            }
            val layout = Layout(pieces, angles)
            if (!layout.isSolved()) return layout
        }
    }
}
