package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.bearyoursoul.ArceuusStairs
import org.rsmod.content.quests.bearyoursoul.BearYourSoul.Companion.BEAR_YOUR_SOUL
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The double stairs of the two Arceuus houses west of the church, on the real map: the left flight led down into the
 * building's wall. Down either flight the player must be able to leave by the house's own door, opened by the general door code.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ArceuusStairsTest {
    private lateinit var flags: CollisionFlagMap

    @Test fun GameTestState.`the south house's left flight leads to its door`() = down(LEFT, 3783, "archeuus_door_double_left_blue", 3784)

    @Test fun GameTestState.`the south house's right flight leads to its door`() = down(RIGHT, 3785, "archeuus_door_double_right_green", 3785)

    @Test fun GameTestState.`the north house's left flight leads to its door`() = down(LEFT, 3801, "archeuus_door_double_left_turquoise", 3802)

    @Test fun GameTestState.`the north house's right flight leads to its door`() = down(RIGHT, 3803, "archeuus_door_double_right_red", 3803)

    @Test
    fun GameTestState.`both flights lead up to the floor above`() = houses {
        for ((stairs, z) in listOf("archeuus_stairs_lower_left" to 3783, "archeuus_stairs_lower_right" to 3785)) {
            locOp(stairs, "Climb", near = CoordGrid(1679, z, 0), radius = 0, from = CoordGrid(1678, if (z == 3783) 3784 else 3785, 0))
            walksTo(CoordGrid(1686, 3792, 1))
        }
    }

    /** Saves from when the left flights led into the wall. */
    @Test
    fun GameTestState.`a player who logs in in the wall at the foot of the stairs can go on`() = houses {
        for (z in listOf(3783, 3801)) {
            val to = CoordGrid(1678, z + 1, 0)
            expectLoginRelocation(1678..1678, z..z, to, "a save from when the stairs led into the wall", level = 0)
            standAt(CoordGrid(1678, z, 0), teleport = true)
            relog()
            server("moved to $to") { check(it.coords == to) { "at ${it.coords}, not $to" } }
        }
    }

    private fun GameTestState.down(stairs: String, z: Int, door: String, doorZ: Int) = houses {
        locOp(stairs, "Climb", near = CoordGrid(1681, z, 1), radius = 0, from = CoordGrid(1685, doorZ, 1))
        walksTo(CoordGrid(1678, doorZ, 0))
        locOp(door, "Open", near = CoordGrid(1678, doorZ, 0), radius = 0, from = CoordGrid(1678, doorZ, 0))
        walksTo(CoordGrid(1674, 3792, 0))
    }

    private fun PlaythroughBuilder.walksTo(to: CoordGrid) {
        server("can walk to $to") { player ->
            val at = player.coords
            check(at.level == to.level) { "at $at, not on the level of $to" }
            if (at != to) {
                val route =
                    RouteFinding(flags).findRoute(level = at.level, srcX = at.x, srcZ = at.z, destX = to.x, destZ = to.z, moveNear = false)
                check(route.success && !route.alternative) { "no way on foot from $at to $to" }
            }
        }
    }

    /** [steps] in a world with the real ground and objects of both houses, and the live server's door code. */
    @Suppress("UNCHECKED_CAST")
    private fun GameTestState.houses(steps: PlaythroughBuilder.() -> Unit) {
        val ground = checkNotNull(realCollision()) { "no real map" }
        val mapLocs = checkNotNull(realMapLocs()) { "no real objects" }
        val doors = (Class.forName("org.rsmod.content.generic.locs.doors.DoorFallback") as Class<out PluginScript>).kotlin
        runPlaythrough(playthrough(BEAR_YOUR_SOUL, ArceuusStairs::class, doors) { steps() }) {
            for (level in 0..1) for (x in X step 8) for (z in Z step 8) {
                for (loc in mapLocs.findAll(ZoneKey.from(CoordGrid(x, z, level))).toList()) {
                    placeMapLoc(loc.coords, locTypes[loc], loc.shape, loc.angle)
                }
            }
            // Last, so the ground is exactly the real one whatever placing the objects did to it.
            flags = GameTestScope::class.java.getDeclaredField("collision").apply { isAccessible = true }.get(this) as CollisionFlagMap
            for (level in 0..1) for (x in X) for (z in Z) {
                if (!ground.isZoneAllocated(x, z, level)) continue
                flags.allocateIfAbsent(x, z, level)
                flags[x, z, level] = ground[x, z, level]
            }
        }
    }

    private companion object {
        const val LEFT = "archeuus_stairs_upper_left"
        const val RIGHT = "archeuus_stairs_upper_right"
        val X = 1664..1695
        val Z = 3776..3815
    }
}
