package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.writingsonthewall.WritingsOnTheWall
import org.rsmod.content.quests.writingsonthewall.WritingsOnTheWall.Companion.WRITINGS_ON_THE_WALL
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.flag.CollisionFlag

/** Probe, never merged: prints the real map around a few landings by failing with it. */
@Execution(ExecutionMode.SAME_THREAD)
class LandingsMapProbeTest {
    @Test fun GameTestState.`lair`() = dump(1612..1640, 9925..9950, listOf(0), listOf(CoordGrid(1624, 9933, 0)))

    @Test
    fun GameTestState.`arceuus up`() =
        dump(1672..1692, 3776..3808, listOf(1), listOf(CoordGrid(1681, 3783, 1), CoordGrid(1681, 3801, 1), CoordGrid(1685, 3785, 1)))

    @Test
    fun GameTestState.`arceuus down`() =
        dump(1668..1690, 3776..3808, listOf(0), listOf(CoordGrid(1678, 3783, 0), CoordGrid(1678, 3784, 0), CoordGrid(1678, 3802, 0)))

    @Test
    fun GameTestState.`tower`() =
        dump(2638..2658, 3210..3230, listOf(2, 3), listOf(CoordGrid(2646, 3221, 2), CoordGrid(2647, 3220, 2), CoordGrid(2647, 3220, 3)))

    @Test fun GameTestState.`thorvald`() = dump(2658..2676, 3684..3702, listOf(0), listOf(CoordGrid(2668, 3694, 0), CoordGrid(2666, 3694, 0)))

    @Test fun GameTestState.`otto`() = dump(2492..2512, 3480..3498, listOf(0), listOf(CoordGrid(2503, 3489, 0), CoordGrid(2500, 3488, 0)))
    @Test fun GameTestState.`brimstail`() = dump(2394..2426, 3400..3430, listOf(0), listOf(CoordGrid(2407, 3411, 0), CoordGrid(2402, 3419, 0), CoordGrid(2405, 3419, 0)))

    @Test fun GameTestState.`menaphos ladder`() = dump(3226..3254, 2792..2820, listOf(0, 1), listOf(CoordGrid(3239, 2806, 0), CoordGrid(3239, 2805, 1), CoordGrid(3240, 2805, 1), CoordGrid(3241, 2806, 1)))

    @Test fun GameTestState.`rogues den passage`() = dump(2939..2967, 5047..5075, listOf(2, 1), listOf(CoordGrid(2953, 5062, 2), CoordGrid(2953, 5060, 2), CoordGrid(2953, 5061, 1)))

    @Test fun GameTestState.`fossil island rope`() = dump(3765..3793, 3807..3835, listOf(0, 1), listOf(CoordGrid(3779, 3820, 0), CoordGrid(3778, 3821, 0), CoordGrid(3779, 3821, 1)))

    @Test fun GameTestState.`tower stairs`() = dump(1621..1649, 3207..3235, listOf(0, 1), listOf(CoordGrid(1634, 3220, 0), CoordGrid(1634, 3220, 1), CoordGrid(1638, 3224, 1)))

    @Test fun GameTestState.`chicken chamber`() = dump(2427..2455, 4367..4395, listOf(0, 1), listOf(CoordGrid(2441, 4380, 0), CoordGrid(2441, 4381, 1)))

    private fun GameTestState.dump(xs: IntRange, zs: IntRange, levels: List<Int>, starts: List<CoordGrid>) {
        val ground = checkNotNull(realCollision()) { "no real map" }
        val mapLocs = checkNotNull(realMapLocs()) { "no real objects" }
        runPlaythrough(playthrough(WRITINGS_ON_THE_WALL, WritingsOnTheWall::class) { expectState(0) }) {
            val out = StringBuilder("\n")
            fun reach(from: CoordGrid, x: Int, z: Int): Boolean {
                if (from.x == x && from.z == z) return true
                val r = RouteFinding(ground).findRoute(level = from.level, srcX = from.x, srcZ = from.z, destX = x, destZ = z, moveNear = false)
                return r.success && !r.alternative
            }
            for (level in levels) {
                for (start in starts.filter { it.level == level }) {
                    out.append("from $start (o walked, . free, x blocked, blank no ground), west edge x=${xs.first}\n")
                    for (z in zs.reversed()) {
                        out.append("$z ")
                        for (x in xs) {
                            out.append(
                                when {
                                    !ground.isZoneAllocated(x, z, level) -> ' '
                                    x == start.x && z == start.z -> 'S'
                                    reach(start, x, z) -> 'o'
                                    ground[x, z, level] and (CollisionFlag.BLOCK_WALK or CollisionFlag.LOC) == 0 -> '.'
                                    else -> 'x'
                                }
                            )
                        }
                        out.append('\n')
                    }
                }
                val zones = xs.flatMap { x -> zs.map { z -> ZoneKey.from(CoordGrid(x, z, level)) } }.distinct()
                for (loc in zones.flatMap { mapLocs.findAll(it).toList() }) {
                    val type = locTypes[loc]
                    if (loc.coords.x !in xs || loc.coords.z !in zs) continue
                    if (type.op.all { it == null } && type.multiLoc.isEmpty()) continue
                    out.append(
                        "${loc.coords.x},${loc.coords.z},$level ${type.internalName}(${type.id}) '${type.name}' shape ${loc.shapeId} angle ${loc.angleId} " +
                            "size ${type.width}x${type.length} access ${type.forceApproachFlags} ops ${type.op.filterNotNull()}\n"
                    )
                }
            }
            error(out.toString())
        }
    }
}
