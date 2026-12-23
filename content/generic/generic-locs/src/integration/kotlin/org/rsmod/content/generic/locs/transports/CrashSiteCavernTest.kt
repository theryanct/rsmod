package org.rsmod.content.generic.locs.transports

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The way to the demonic gorillas (Wiki "Demonic gorilla/Strategies": "north-west of the Grand Tree through the opening
 * in the fence. Once through the fence run north-east to enter the cavern"): the Crash Site Cavern rows of
 * `loc_transports_hand.tsv`. The fence's Pass-through form is the Monkey Madness II stand-in content/bosses places
 * (specs/demonic_gorilla.toml [arena] stand_ins); here it is placed as the map has the fence. The rows take a player through, and on the
 * booted server's real map the whole trip walks: the Stronghold to the fence, the crash site to the cavern entrance,
 * the cavern landing to every demonic gorilla's spawn and to the rope, and the rope's landing back to the fence.
 */
@Execution(ExecutionMode.SAME_THREAD)
class CrashSiteCavernTest {
    @Test
    fun GameTestState.`the fence, the cavern entrance and the rope lead where the rows say`() =
        runGameTest(TransportFallback::class) {
            use("mm2_stronghold_fence_broken", "Pass-through", FENCE_STRONGHOLD, FENCE, STRONGHOLD_SIDE, CRASH_SIDE)
            use("mm2_stronghold_fence_broken", "Pass-through", FENCE_CRASH, FENCE, CRASH_SIDE, STRONGHOLD_SIDE)
            use("mm2_cavern_entrance", "Enter", ENTRANCE, ENTRANCE_SHAPE, OUTSIDE, INSIDE)
            use("mm2_cave_boss_exit", "Climb-up", ROPE, ROPE_SHAPE, INSIDE, OUTSIDE)
        }

    @Test
    fun GameTestState.`the real map places the fence, the entrance and the rope as the rows assume`() =
        runAdvancedGameTest { advanced ->
            val registry = advanced.readOnly.locRegistry
            val bad = ArrayList<String>()
            for ((id, at, shape) in MAP_LOCS) {
                val found =
                    registry.findAll(ZoneKey.from(at)).any {
                        it.id == id && it.coords == at && it.shape == shape.first && it.angle == shape.second
                    }
                if (!found) bad += "loc $id is not at $at as $shape on the real map"
            }
            check(bad.isEmpty()) { bad.joinToString("\n") }
        }

    @Test
    fun GameTestState.`every landing walks on to the next loc and the cavern reaches every gorilla`() =
        runAdvancedGameTest { advanced ->
            val real = advanced.readOnly.collision
            val routes = RouteFinding(real)
            val bad = ArrayList<String>()
            for (c in listOf(STRONGHOLD, STRONGHOLD_SIDE, CRASH_SIDE, OUTSIDE, INSIDE)) {
                if (walkable(real, c)) continue
                val near = (-3..3).flatMap { dx -> (-3..3).map { dz -> c.translate(dx, dz) } }.filter { walkable(real, it) }
                bad += "$c is not walkable; walkable within 3: ${near.joinToString { "${it.x},${it.z}" }}"
            }
            // The trip: Stronghold -> fence -> crash site -> entrance; cavern -> rope; rope's landing -> fence -> Stronghold.
            fun walk(what: String, from: CoordGrid, to: CoordGrid, w: Int = 1, l: Int = 1, shape: Int = -1, angle: Int = 0) {
                val route =
                    routes.findRoute(
                        level = from.level, srcX = from.x, srcZ = from.z, destX = to.x, destZ = to.z,
                        destWidth = w, destLength = l, locShape = shape, locAngle = angle,
                        moveNear = false, maxWaypoints = 200,
                    )
                if (!route.success || route.alternative) bad += "$what: no walk from $from to $to (success=${route.success})"
            }
            walk("Stronghold to the fence", STRONGHOLD, FENCE_STRONGHOLD, shape = FENCE.first.id, angle = FENCE.second.id)
            walk("crash site to the cavern entrance", CRASH_SIDE, ENTRANCE, 3, 2, ENTRANCE_SHAPE.first.id)
            walk("cavern landing to the rope", INSIDE, ROPE, shape = ROPE_SHAPE.first.id)
            for (g in GORILLAS) walk("cavern landing to the gorilla spawn $g", INSIDE, g)
            walk("rope's landing to the fence", OUTSIDE, FENCE_CRASH, shape = FENCE.first.id, angle = FENCE.second.id)
            walk("fence back into the Stronghold", STRONGHOLD_SIDE, STRONGHOLD)
            check(bad.isEmpty()) { "Crash Site Cavern trip cut off:\n" + bad.joinToString("\n") }
        }

    private fun GameTestScope.use(
        name: String,
        op: String,
        at: CoordGrid,
        shape: Pair<LocShape, LocAngle>,
        stand: CoordGrid,
        expected: CoordGrid,
    ) {
        val type = findLocTypes { it.internalName == name }.first()
        val slot = type.op.indexOfFirst { it.equals(op, ignoreCase = true) } + 1
        check(slot in 1..3) { "$name has no '$op' op (ops=${type.op.toList()})" }
        allocZoneCollision(at)
        val loc = placeMapLoc(at, type, shape.first, shape.second)
        allocZoneCollision(stand)
        player.teleport(stand)
        when (slot) {
            1 -> player.opLoc1(loc)
            2 -> player.opLoc2(loc)
            else -> player.opLoc3(loc)
        }
        var ticks = 0
        while (player.coords != expected && ticks < 6) {
            advance(ticks = 1)
            ticks++
        }
        assertEquals(expected, player.coords, "$name '$op' at $at")
    }

    private fun walkable(map: CollisionFlagMap, c: CoordGrid): Boolean =
        map.isZoneAllocated(c.x, c.z, c.level) && map[c.x, c.z, c.level] and BLOCKING == 0

    private companion object {
        /** Cache map: mm2_stronghold_fence_multi's two placements (wall, south side), the cavern entrance, the rope. */
        val FENCE_STRONGHOLD = CoordGrid(2435, 3520, 0)
        val FENCE_CRASH = CoordGrid(1987, 5568, 0)
        val ENTRANCE = CoordGrid(2026, 5612, 0)
        val ROPE = CoordGrid(2129, 5647, 0)
        val FENCE = LocShape.WallStraight to LocAngle.South
        val ENTRANCE_SHAPE = LocShape.CentrepieceDiagonal to LocAngle.West
        val ROPE_SHAPE = LocShape.CentrepieceStraight to LocAngle.West
        /** mm2_stronghold_fence_multi, mm2_cavern_entrance, mm2_cave_boss_exit. */
        val MAP_LOCS =
            listOf(
                Triple(28807, FENCE_STRONGHOLD, FENCE),
                Triple(28807, FENCE_CRASH, FENCE),
                Triple(28686, ENTRANCE, ENTRANCE_SHAPE),
                Triple(28687, ROPE, ROPE_SHAPE),
            )
        /** The rows' tiles: the fence's Stronghold and crash-site sides, before the entrance, beside the rope. */
        val STRONGHOLD_SIDE = CoordGrid(2435, 3519, 0)
        val CRASH_SIDE = CoordGrid(1987, 5569, 0)
        val OUTSIDE = CoordGrid(2026, 5611, 0)
        val INSIDE = CoordGrid(2129, 5646, 0)
        /** Inside the Tree Gnome Stronghold, south-east of the fence (walkable on the cache map). */
        val STRONGHOLD = CoordGrid(2440, 3514, 0)
        /** world-spawns npcs_members_dungeons.toml: every demonic gorilla's spawn (south-west tile; size 2). */
        val GORILLAS =
            listOf(
                24 to 19, 24 to 41, 24 to 49, 25 to 13, 31 to 12, 32 to 19, 34 to 44, 46 to 19, 47 to 26,
                47 to 41, 48 to 13, 52 to 9, 54 to 19, 54 to 40, 54 to 47, 57 to 27, 59 to 14, 63 to 29,
            ).map { (x, z) -> CoordGrid(2048 + x, 5632 + z, 0) } +
                listOf(0 to 19, 11 to 44, 18 to 39, 19 to 48, 30 to 46, 40 to 26, 40 to 36, 40 to 46, 45 to 26, 7 to 28)
                    .map { (x, z) -> CoordGrid(2112 + x, 5632 + z, 0) }
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
