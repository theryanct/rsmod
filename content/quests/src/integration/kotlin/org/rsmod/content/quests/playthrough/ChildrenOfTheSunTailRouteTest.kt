package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.childrenofthesun.ChildrenOfTheSun
import org.rsmod.routefinder.RouteFinding

/**
 * Regression (Ryan, b81): the tailed guard never reached the hideout, so the overheard cutscene
 * never played. The playthrough runner forces the tail's end state, so this walks the guard's
 * route on the real map: every leg must be a full route (no "move near" fallback), except the
 * last, which may stop at the hideout's doorstep (the quest accepts 2 tiles there).
 */
@Execution(ExecutionMode.SAME_THREAD)
class ChildrenOfTheSunTailRouteTest {
    @Test
    fun GameTestState.`the bag guard can walk every leg of his route`() = runBasicGameTest {
        val routes = RouteFinding(collision)
        val route = ChildrenOfTheSun.ROUTE
        val bad = ArrayList<String>()
        for (leg in 0 until route.lastIndex) {
            val from = route[leg]
            val to = route[leg + 1]
            val last = leg + 1 == route.lastIndex
            val result =
                routes.findRoute(
                    level = from.level,
                    srcX = from.x,
                    srcZ = from.z,
                    destX = to.x,
                    destZ = to.z,
                    moveNear = last,
                )
            val end = result.waypoints.lastOrNull()
            val reached =
                result.success &&
                    (!result.alternative ||
                        (last && end != null && maxOf(abs(end.x - to.x), abs(end.z - to.z)) <= 2))
            if (!reached) bad += "leg $leg: $from -> $to (success=${result.success}, end=$end)"
        }
        if (bad.isNotEmpty()) {
            // diag: the real route from the 2nd waypoint to the hideout, to re-pick waypoints.
            val from = route[1]
            val to = route.last()
            val full =
                routes.findRoute(
                    level = from.level,
                    srcX = from.x,
                    srcZ = from.z,
                    destX = to.x,
                    destZ = to.z,
                    moveNear = true,
                )
            bad += "full $from -> $to: success=${full.success} alt=${full.alternative} " +
                "waypoints=${full.waypoints.map { "${it.x},${it.z}" }}"
        }
        check(bad.isEmpty()) { "Guard route legs not walkable:\n" + bad.joinToString("\n") }
    }

    private fun abs(value: Int): Int = kotlin.math.abs(value)
}
