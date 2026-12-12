package org.rsmod.content.quests.playthrough

/**
 * Npcs a step spawned, sampled after every tick of the step (PT 3: the Gardener spawns on the first
 * dig and is gone inside that one step, so no between-step sample ever saw him).
 *
 * Credits (each read only through Quest Helper's id match, [qhNpcMatch], never by tile alone):
 * - the step's start value V, when the npc's streak of live, shown samples began at a tick read
 *   while the quest var was V and lasted >= [MIN_TICKS] ticks in this step (a kill spawn that moves
 *   the quest on within a tick: Big Chompy 45);
 * - any value W, when the npc was live and shown for >= [MIN_TICKS] consecutive ticks read at W.
 * A streak that started after the var left V never credits V, and V+1 gets nothing from a streak
 * unless it has its own [MIN_TICKS] ticks at V+1. Streaks never span steps.
 */
internal class InStepSightings {
    /** One npc at one tick: [key] is its identity (the Npc), ids as for [qhNpcMatch]. */
    data class Sample(val key: Any, val x: Int, val z: Int, val level: Int, val baseId: Int, val shownId: Int, val alive: Boolean, val shown: Boolean)

    data class Credit(val x: Int, val z: Int, val level: Int, val baseId: Int, val shownId: Int)

    /** A live streak: total ticks, the value at its first tick, the value now and ticks at it. */
    private class Streak(var total: Int, val firstValue: Int, var value: Int, var atValue: Int) {
        val credited = HashSet<Int>()
    }

    private val streaks = HashMap<Any, Streak>()
    private val credits = HashMap<Int, MutableList<Credit>>()
    private var stepStart = Int.MIN_VALUE

    /** One post-advance sample of the step's own spawns, at quest [value]. */
    fun sample(value: Int, samples: List<Sample>) {
        val live = samples.filter { it.alive && it.shown }
        val keys = live.mapTo(HashSet()) { it.key }
        streaks.keys.retainAll(keys)
        for (s in live) {
            val st = streaks.getOrPut(s.key) { Streak(0, value, value, 0) }
            st.total++
            if (st.value == value) {
                st.atValue++
            } else {
                st.value = value
                st.atValue = 1
            }
            val c = Credit(s.x, s.z, s.level, s.baseId, s.shownId)
            if (st.total >= MIN_TICKS && st.firstValue == stepStart) credit(st, stepStart, c)
            // The start value only through the line above: a W, V, V streak began after V.
            if (st.atValue >= MIN_TICKS && (value != stepStart || st.firstValue == stepStart)) {
                credit(st, value, c)
            }
        }
    }

    private fun credit(st: Streak, value: Int, c: Credit) {
        if (st.credited.add(value)) credits.getOrPut(value) { ArrayList() } += c
    }

    /** A step starts at quest value [startValue]: streaks never span steps. */
    fun startStep(startValue: Int) {
        streaks.clear()
        stepStart = startValue
    }

    /** The credits for [value], removed (each value is judged once). */
    fun take(value: Int): List<Credit> = credits.remove(value).orEmpty()

    /** Some credit within [radius] of the QH point whose npc is one of the step's [targetIds]. */
    fun matches(credits: List<Credit>, x: Int, z: Int, level: Int, radius: Int, targetIds: Set<Int>): Boolean =
        credits.any { c ->
            c.level == level && kotlin.math.abs(c.x - x) <= radius && kotlin.math.abs(c.z - z) <= radius &&
                qhNpcMatch(c.baseId, c.shownId, targetIds)
        }

    companion object {
        const val MIN_TICKS = 2
    }
}
