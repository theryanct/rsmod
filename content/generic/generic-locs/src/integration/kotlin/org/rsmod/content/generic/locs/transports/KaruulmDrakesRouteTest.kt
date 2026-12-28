package org.rsmod.content.generic.locs.transports

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag
import org.rsmod.routefinder.reach.ReachStrategy

/**
 * The way to the Karuulm drakes and sulphur lizards and back (rsmod-backlog#1631), on the real map. The elevator lands
 * in the Tasakaal's chamber; its east Rocks (34544, agility.tsv) lead into a corridor to the "Steps" (34530) up to the
 * middle level, where `loc_transports_hand.tsv` lands the player east of the top piece (34531). From there a route
 * reaches a drake of the regular room and a sulphur lizard, and back to the top piece. The task-only drake room beyond
 * the Tunnel (34516; Wiki "Tunnel (Karuulm Slayer Dungeon)") holds six of the drakes; the tunnel is not built, so no
 * route may reach it from the landing. The same two pieces at 1314,10188 climb from the middle level to the upper one:
 * the greater demons stand on the middle level, the fire giants on the upper one.
 */
@Execution(ExecutionMode.SAME_THREAD)
class KaruulmDrakesRouteTest {
    @Test
    fun GameTestState.`the steps climb up to the middle level and back down`() =
        runGameTest(TransportFallback::class) {
            climb("karuulm_wall_stairs", STAIRS, LocAngle.South, FOOT, LANDING)
            climb("karuulm_wall_stairs_top", STAIRS_TOP, LocAngle.North, LANDING, FOOT)
        }

    @Test
    fun GameTestState.`the second steps climb up to the upper level and back down`() =
        runGameTest(TransportFallback::class) {
            climb("karuulm_wall_stairs", STAIRS2, LocAngle.South, FOOT2, LANDING2)
            climb("karuulm_wall_stairs_top", STAIRS2_TOP, LocAngle.North, LANDING2, FOOT2)
        }

    @Test
    fun GameTestState.`a player walks from the elevator to the steps, and up there to a drake and a lizard and back`() =
        runAdvancedGameTest { advanced ->
            val real = advanced.readOnly.collision
            val registry = advanced.readOnly.locRegistry
            val routes = RouteFinding(real, searchMapSize = WIDE, ringBufferSize = WIDE * WIDE)
            fun placed(at: CoordGrid, id: Int): BoundLocInfo {
                val loc =
                    registry.findAll(ZoneKey.from(at)).firstOrNull { it.coords == at && it.id == id }
                        ?: error("no loc $id at $at: ${registry.findAll(ZoneKey.from(at)).filter { it.coords == at }.map { it.id }.toList()}")
                return BoundLocInfo(loc, checkNotNull(cacheTypes.locs[loc.id]))
            }
            val problems = ArrayList<String>()
            fun toLoc(what: String, from: CoordGrid, at: CoordGrid, id: Int) {
                val loc = placed(at, id)
                val route =
                    routes.findRoute(
                        level = from.level, srcX = from.x, srcZ = from.z, destX = loc.coords.x, destZ = loc.coords.z,
                        destWidth = loc.width, destLength = loc.length, locAngle = loc.angleId, locShape = loc.shapeId,
                        blockAccessFlags = loc.forceApproachFlags, moveNear = false, maxWaypoints = 400,
                    )
                val end = route.waypoints.lastOrNull()?.let { CoordGrid(it.x, it.z, from.level) } ?: from
                val ok = route.success && !route.alternative && reaches(real, end, loc)
                println("Karuulm route, $what: $from -> ${loc.id} at $at: ${if (ok) "ok" else "FAILS"}")
                if (!ok) problems += "$what: $from -> ${loc.id} at $at (success=${route.success} alternative=${route.alternative})"
            }
            fun toTile(what: String, from: CoordGrid, to: CoordGrid) {
                val route =
                    routes.findRoute(
                        level = from.level, srcX = from.x, srcZ = from.z, destX = to.x, destZ = to.z,
                        moveNear = false, maxWaypoints = 400,
                    )
                val ok = route.success && !route.alternative
                println("Karuulm route, $what: $from -> $to: ${if (ok) "ok" else "FAILS"}")
                if (!ok) problems += "$what: $from -> $to (success=${route.success} alternative=${route.alternative})"
            }
            for (tile in listOf(ELEVATOR_LAND, PAST_ROCKS, FOOT, LANDING, FOOT2, LANDING2) + DRAKES + LIZARDS + DEMONS + GIANTS) {
                if (!walkable(real, tile)) problems += "tile $tile: blocked or unloaded"
            }
            toLoc("in: the elevator's landing to the chamber's east rocks", ELEVATOR_LAND, ROCKS, ROCKS_ID)
            toLoc("in: past the rocks to the steps", PAST_ROCKS, STAIRS, STAIRS_ID)
            for (drake in DRAKES) toTile("up: the steps' landing to a drake of the regular room", LANDING, drake)
            for (lizard in LIZARDS) toTile("up: the steps' landing to a sulphur lizard", LANDING, lizard)
            toLoc("back: the drake to the top of the steps", DRAKE, STAIRS_TOP, STAIRS_TOP_ID)
            toLoc("back: the lizard to the top of the steps", LIZARD, STAIRS_TOP, STAIRS_TOP_ID)
            toLoc("out: the foot of the steps back to the rocks", FOOT, ROCKS, ROCKS_ID)
            for (demon in DEMONS) toTile("middle level: the steps' landing to a greater demon", LANDING, demon)
            toLoc("middle level: the steps' landing to the second steps", LANDING, STAIRS2, STAIRS_ID)
            for (giant in GIANTS) toTile("upper level: the second steps' landing to a fire giant", LANDING2, giant)
            toLoc("back: a fire giant to the top of the second steps", GIANTS[0], STAIRS2_TOP, STAIRS_TOP_ID)
            toLoc("back: a greater demon to the top of the first steps", DEMONS[0], STAIRS_TOP, STAIRS_TOP_ID)
            for (drake in TASK_ONLY_DRAKES) {
                if (!walkable(real, drake)) problems += "task-only drake tile $drake: blocked or unloaded"
                val route =
                    routes.findRoute(
                        level = LANDING.level, srcX = LANDING.x, srcZ = LANDING.z, destX = drake.x, destZ = drake.z,
                        moveNear = false, maxWaypoints = 400,
                    )
                val reached = route.success && !route.alternative
                println("Karuulm route, no tunnel: $LANDING -> task-only drake $drake: ${if (reached) "REACHED" else "not reached (ok)"}")
                if (reached) problems += "the task-only drake at $drake is reachable without the tunnel"
            }
            check(problems.isEmpty()) { problems.joinToString("\n") }
        }

    private fun GameTestScope.climb(name: String, at: CoordGrid, angle: LocAngle, stand: CoordGrid, expected: CoordGrid) {
        val type = findLocTypes { it.internalName == name }.first()
        check(type.op.getOrNull(0).equals("Climb", ignoreCase = true)) { "$name op1 is not Climb (ops=${type.op.toList()})" }
        allocZoneCollision(at)
        val loc = placeMapLoc(at, type, LocShape.CentrepieceStraight, angle)
        allocZoneCollision(stand)
        player.teleport(stand)
        player.opLoc1(loc)
        var ticks = 0
        while (player.coords != expected && ticks < 6) {
            advance(ticks = 1)
            ticks++
        }
        assertEquals(expected, player.coords, "$name 'Climb' at $at")
    }

    private fun reaches(map: CollisionFlagMap, from: CoordGrid, loc: BoundLocInfo): Boolean =
        ReachStrategy.reached(
            flags = map,
            level = from.level,
            srcX = from.x,
            srcZ = from.z,
            destX = loc.coords.x,
            destZ = loc.coords.z,
            destWidth = loc.width,
            destLength = loc.length,
            srcSize = 1,
            locAngle = loc.angleId,
            locShape = loc.shapeId,
            blockAccessFlags = loc.forceApproachFlags,
        )

    private fun walkable(map: CollisionFlagMap, c: CoordGrid): Boolean =
        map.isZoneAllocated(c.x, c.z, c.level) && map[c.x, c.z, c.level] and BLOCKING == 0

    private companion object {
        /** KaruulmElevator.DUNGEON. */
        val ELEVATOR_LAND = CoordGrid(1311, 10188, 0)
        /** The cache map: the chamber's east Rocks, 2x1 (angle 1); agility.tsv's far side. */
        const val ROCKS_ID = 34544
        val ROCKS = CoordGrid(1321, 10205, 0)
        val PAST_ROCKS = CoordGrid(1322, 10205, 0)
        /** The cache map: karuulm_wall_stairs (level 0, angle 3) and karuulm_wall_stairs_top (level 1, angle 1). */
        const val STAIRS_ID = 34530
        const val STAIRS_TOP_ID = 34531
        val STAIRS = CoordGrid(1330, 10205, 0)
        val STAIRS_TOP = CoordGrid(1330, 10205, 1)
        /** loc_transports_hand.tsv's tiles. */
        val FOOT = CoordGrid(1329, 10205, 0)
        val LANDING = CoordGrid(1334, 10205, 1)
        /** The cache map: the second flight, the same pieces and angles one level up; loc_transports_hand.tsv's tiles. */
        val STAIRS2 = CoordGrid(1314, 10188, 1)
        val STAIRS2_TOP = CoordGrid(1314, 10188, 2)
        val FOOT2 = CoordGrid(1313, 10188, 1)
        val LANDING2 = CoordGrid(1318, 10188, 2)
        /** Every drake spawn of the regular room and every sulphur lizard spawn (npcs_members.toml), 7 + 13. */
        val DRAKES =
            listOf(
                CoordGrid(1301, 10240, 1),
                CoordGrid(1307, 10232, 1),
                CoordGrid(1308, 10253, 1),
                CoordGrid(1309, 10246, 1),
                CoordGrid(1310, 10239, 1),
                CoordGrid(1317, 10234, 1),
                CoordGrid(1319, 10241, 1),
            )
        val LIZARDS =
            listOf(
                CoordGrid(1326, 10179, 1),
                CoordGrid(1326, 10183, 1),
                CoordGrid(1327, 10172, 1),
                CoordGrid(1330, 10183, 1),
                CoordGrid(1331, 10178, 1),
                CoordGrid(1333, 10171, 1),
                CoordGrid(1334, 10189, 1),
                CoordGrid(1335, 10178, 1),
                CoordGrid(1335, 10186, 1),
                CoordGrid(1336, 10182, 1),
                CoordGrid(1340, 10180, 1),
                CoordGrid(1340, 10185, 1),
                CoordGrid(1346, 10182, 1),
            )
        /** Every greater demon (middle level) and fire giant (upper level) spawn of the dungeon (npcs_members.toml), 9 + 13. */
        val DEMONS =
            listOf(
                CoordGrid(1272, 10204, 1),
                CoordGrid(1273, 10199, 1),
                CoordGrid(1277, 10195, 1),
                CoordGrid(1278, 10207, 1),
                CoordGrid(1279, 10200, 1),
                CoordGrid(1279, 10213, 1),
                CoordGrid(1283, 10210, 1),
                CoordGrid(1284, 10199, 1),
                CoordGrid(1287, 10207, 1),
            )
        val GIANTS =
            listOf(
                CoordGrid(1269, 10211, 2),
                CoordGrid(1272, 10194, 2),
                CoordGrid(1273, 10212, 2),
                CoordGrid(1274, 10197, 2),
                CoordGrid(1275, 10209, 2),
                CoordGrid(1277, 10203, 2),
                CoordGrid(1277, 10215, 2),
                CoordGrid(1280, 10214, 2),
                CoordGrid(1281, 10205, 2),
                CoordGrid(1282, 10200, 2),
                CoordGrid(1282, 10209, 2),
                CoordGrid(1286, 10203, 2),
                CoordGrid(1287, 10210, 2),
            )
        val DRAKE = DRAKES[4]
        val LIZARD = LIZARDS[9]
        /** The six drakes east of the Tunnel (the cache map: x 1330-1335, z 10238-10239), the Wiki's task-only room. */
        val TASK_ONLY_DRAKES =
            listOf(
                CoordGrid(1341, 10243, 1),
                CoordGrid(1342, 10235, 1),
                CoordGrid(1347, 10229, 1),
                CoordGrid(1348, 10242, 1),
                CoordGrid(1349, 10236, 1),
                CoordGrid(1356, 10239, 1),
            )
        const val WIDE = 320
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
