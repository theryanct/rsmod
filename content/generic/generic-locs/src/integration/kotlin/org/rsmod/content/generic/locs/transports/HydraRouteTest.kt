package org.rsmod.content.generic.locs.transports

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag
import org.rsmod.routefinder.reach.ReachStrategy

/**
 * The way to the Alchemical Hydra and back, on the booted server's real map (Karuulm Slayer Dungeon, level 0). The
 * elevator lands in the Tasakaal's chamber; its north Rocks (34544, Climb: agility.tsv) lead into the hydras' cave; that
 * cave's Rocks (34548) climb up to the room in front of the Alchemical door (34553 and 34554, the door's two halves);
 * through the door is his chamber. Each walk is a route that ends in the loc's reach, no fallback (printed): in, from
 * inside his chamber back to the door, and out to the elevator's cave exit (34514).
 */
@Execution(ExecutionMode.SAME_THREAD)
class HydraRouteTest {
    @Test
    fun GameTestState.`a player walks to the alchemical hydra's door, into his chamber and back out on the real map`() =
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
            fun leg(what: String, from: CoordGrid, at: CoordGrid, id: Int) {
                if (!walkable(real, from)) {
                    problems += "$what: start $from is blocked or unloaded"
                    return
                }
                val loc = placed(at, id)
                val route =
                    routes.findRoute(
                        level = from.level, srcX = from.x, srcZ = from.z, destX = loc.coords.x, destZ = loc.coords.z,
                        destWidth = loc.width, destLength = loc.length, locAngle = loc.angleId, locShape = loc.shapeId,
                        blockAccessFlags = loc.forceApproachFlags, moveNear = false, maxWaypoints = 400,
                    )
                val end = route.waypoints.lastOrNull()?.let { CoordGrid(it.x, it.z, from.level) } ?: from
                val ok = route.success && !route.alternative && reaches(real, end, loc)
                println("Hydra route, $what: $from -> ${loc.id} at $at: ${if (ok) "ok" else "FAILS"} ${route.waypoints.map { "${it.x},${it.z}" }}")
                if (!ok) problems += "$what: $from -> ${loc.id} at $at (success=${route.success} alternative=${route.alternative}); ${near(real, loc)}"
            }
            val landings =
                listOf(ROCKS_NORTH, CLIMB_TOP, CLIMB_BOTTOM, ROCKS_SOUTH, DOOR_OUTSIDE, DOOR_INSIDE) +
                    listOf(WEST_IN, WEST_OUT, EAST_IN, EAST_OUT)
            for (land in landings) {
                if (!walkable(real, land)) problems += "landing $land: blocked"
            }
            leg("in: the elevator's landing to the Tasakaal chamber's north rocks", ELEVATOR_LAND, STEPOVER, STEPOVER_ID)
            leg("in: over the rocks to the climb up to his door", ROCKS_NORTH, CLIMB, CLIMB_ID)
            leg("in: the top of the climb to the Alchemical door", CLIMB_TOP, DOOR, DOOR_ID)
            leg("in: the top of the climb to the door's other half", CLIMB_TOP, DOOR_M, DOOR_M_ID)
            leg("out: through the door, his chamber's side, back to the door", DOOR_INSIDE, DOOR, DOOR_ID)
            leg("out: deep in his chamber to the door", CHAMBER, DOOR, DOOR_ID)
            leg("out: the door's outside landing to the climb down", DOOR_OUTSIDE, CLIMB, CLIMB_ID)
            leg("out: the bottom of the climb to the rocks", CLIMB_BOTTOM, STEPOVER, STEPOVER_ID)
            leg("out: back in the Tasakaal chamber to the cave exit", ROCKS_SOUTH, CAVE_EXIT, CAVE_EXIT_ID)
            leg("west: the elevator's landing to the chamber's west rocks", ELEVATOR_LAND, WEST_ROCKS, STEPOVER_ID)
            leg("west: from their far side back to them", WEST_OUT, WEST_ROCKS, STEPOVER_ID)
            leg("west: from their chamber side to the cave exit", WEST_IN, CAVE_EXIT, CAVE_EXIT_ID)
            leg("east: the elevator's landing to the chamber's east rocks", ELEVATOR_LAND, EAST_ROCKS, STEPOVER_ID)
            leg("east: from their far side back to them", EAST_OUT, EAST_ROCKS, STEPOVER_ID)
            leg("east: from their chamber side to the cave exit", EAST_IN, CAVE_EXIT, CAVE_EXIT_ID)
            check(problems.isEmpty()) { problems.joinToString("\n") }
        }

    /** The walkable tiles within 3 of [loc] that the game's reach check takes. */
    private fun near(map: CollisionFlagMap, loc: BoundLocInfo): String {
        val tiles = ArrayList<String>()
        for (dx in -3..(loc.width + 2)) for (dz in -3..(loc.length + 2)) {
            val t = loc.coords.translate(dx, dz)
            if (walkable(map, t) && reaches(map, t, loc)) tiles += "${t.x},${t.z}"
        }
        return "tiles in its reach: $tiles"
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
        const val CAVE_EXIT_ID = 34514
        val CAVE_EXIT = CoordGrid(1311, 10185, 0)
        /** The cache map: the north Rocks out of the Tasakaal chamber, 2x1; agility.tsv's sides. */
        const val STEPOVER_ID = 34544
        val STEPOVER = CoordGrid(1311, 10215, 0)
        val ROCKS_SOUTH = CoordGrid(1311, 10214, 0)
        val ROCKS_NORTH = CoordGrid(1311, 10216, 0)
        /** The chamber's west and east Rocks (the same loc, turned: 1x2 on the cache map); agility.tsv's sides. */
        val WEST_ROCKS = CoordGrid(1302, 10205, 0)
        val WEST_IN = CoordGrid(1303, 10205, 0)
        val WEST_OUT = CoordGrid(1301, 10205, 0)
        val EAST_ROCKS = CoordGrid(1321, 10205, 0)
        val EAST_IN = CoordGrid(1320, 10205, 0)
        val EAST_OUT = CoordGrid(1322, 10205, 0)
        /** The Rocks up to the room before his door, 2x1; agility.tsv's sides. */
        const val CLIMB_ID = 34548
        val CLIMB = CoordGrid(1351, 10251, 0)
        val CLIMB_BOTTOM = CoordGrid(1351, 10250, 0)
        val CLIMB_TOP = CoordGrid(1351, 10252, 0)
        /** The Alchemical door's two halves (walls on the east edge of x 1355), and the tiles either side of it. */
        const val DOOR_ID = 34553
        const val DOOR_M_ID = 34554
        val DOOR = CoordGrid(1355, 10259, 0)
        val DOOR_M = CoordGrid(1355, 10258, 0)
        val DOOR_OUTSIDE = CoordGrid(1354, 10259, 0)
        val DOOR_INSIDE = CoordGrid(1356, 10259, 0)
        /** A tile in the middle of his chamber (the cache map: x 1356-1379, z 10251-10279). */
        val CHAMBER = CoordGrid(1367, 10265, 0)
        const val WIDE = 320
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
