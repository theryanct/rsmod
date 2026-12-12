package org.rsmod.content.quests.playthrough

/**
 * Npcs a step spawned, sampled after every tick of the step (PT 3: the Gardener spawns on the first
 * dig, attacks and dies inside that one step, so no between-step sample ever saw him).
 *
 * A sighting is credited only after the same npc is seen alive and shown in [MIN_TICKS] consecutive
 * samples, to the quest value read at the tick that completes the streak. Credits are kept apart from
 * the runner's unnamed `visibleDuring` tiles: [credited] is read only through Quest Helper's id match
 * ([qhNpcMatch]), so a different npc spawned in-step never stands in for QH's.
 */
internal class InStepSightings {
    /** One npc at one tick: [key] is its identity (the Npc), ids as for [qhNpcMatch]. */
    data class Sample(val key: Any, val x: Int, val z: Int, val level: Int, val baseId: Int, val shownId: Int, val alive: Boolean, val shown: Boolean)

    data class Credit(val x: Int, val z: Int, val level: Int, val baseId: Int, val shownId: Int)

    private val streaks = HashMap<Any, Int>()
    private val credits = HashMap<Int, MutableList<Credit>>()

    /** One post-advance sample of the step's own spawns, at quest [value]. */
    fun sample(value: Int, samples: List<Sample>) {
        val live = samples.filter { it.alive && it.shown }
        val keys = live.mapTo(HashSet()) { it.key }
        streaks.keys.retainAll(keys)
        for (s in live) {
            val n = (streaks[s.key] ?: 0) + 1
            streaks[s.key] = n
            if (n == MIN_TICKS) credits.getOrPut(value) { ArrayList() } += Credit(s.x, s.z, s.level, s.baseId, s.shownId)
        }
    }

    /** A step ended (or none is running): streaks never span steps. */
    fun endStep() = streaks.clear()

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
