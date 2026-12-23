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
 * The way to the Corporeal Beast and back, on the booted server's real map (wiki-cache Shortest Path
 * transports.tsv:6777-6778, in loc_transports.tsv): from Ferox Enclave to the cave entrance (678) north-east of it;
 * Enter lands in the lobby (copy A, level 2), which walks to the passage (677) into his room and to the cave exit (679);
 * from inside his room the passage is reached again (the way out); Exit lands beside the entrance. The games necklace
 * lands in the second copy (B, the Wiki's 2967,4254), which walks to its own passage. Each walk is a route that ends in
 * the loc's reach, no fallback (printed, with the passage's reach tiles on both sides for the spec's land tiles).
 */
@Execution(ExecutionMode.SAME_THREAD)
class CorpRouteTest {
    @Test
    fun GameTestState.`a player walks to the corporeal beast's passage and back out on the real map`() =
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
                println("Corp route, $what: $from -> ${loc.id} at $at: ${if (ok) "ok" else "FAILS"} ${route.waypoints.map { "${it.x},${it.z}" }}")
                if (!ok) problems += "$what: $from -> ${loc.id} at $at (success=${route.success} alternative=${route.alternative}); ${near(real, loc)}"
            }
            val passage = placed(PASSAGE, PASSAGE_ID)
            println("Corp passage: ${passage.width}x${passage.length} angle ${passage.angleId} shape ${passage.shapeId}; ${near(real, passage)}")
            leg("in: Ferox Enclave to the cave entrance", FEROX, CAVE, CAVE_ID)
            leg("in: the cave's lobby landing to the passage", LOBBY_LAND, PASSAGE, PASSAGE_ID)
            leg("out: inside his room to the passage", ROOM, PASSAGE, PASSAGE_ID)
            leg("out: the lobby landing to the cave exit", LOBBY_LAND, CAVE_EXIT, CAVE_EXIT_ID)
            leg("back: the surface landing to the cave entrance", SURFACE_LAND, CAVE, CAVE_ID)
            leg("in: the games necklace landing to the second passage", NECKLACE_LAND, PASSAGE_B, PASSAGE_ID)
            // PROBE (one run, then removed): the passage's size and reach tiles for the spec's land tiles.
            problems += "PROBE passage A ${passage.width}x${passage.length} angle ${passage.angleId} shape ${passage.shapeId}; ${near(real, passage)}"
            val passageB = placed(PASSAGE_B, PASSAGE_ID)
            problems += "PROBE passage B ${near(real, passageB)}; exit ${near(real, placed(CAVE_EXIT, CAVE_EXIT_ID))}"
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
        const val CAVE_ID = 678
        const val CAVE_EXIT_ID = 679
        const val PASSAGE_ID = 677
        /**
         * Open Wilderness just east of Ferox Enclave (CI 51217385183: from 3150,3635, among its buildings, there was no
         * route; the Enclave's own way out isn't this boss's route).
         */
        val FEROX = CoordGrid(3165, 3640, 0)
        val CAVE = CoordGrid(3201, 3679, 0)
        /** loc_transports.tsv: Enter lands here (copy A), Exit lands on [SURFACE_LAND]. */
        val LOBBY_LAND = CoordGrid(2964, 4382, 2)
        val SURFACE_LAND = CoordGrid(3206, 3681, 0)
        val CAVE_EXIT = CoordGrid(2963, 4382, 2)
        val PASSAGE = CoordGrid(2971, 4382, 2)
        /** A tile in the middle of his room (the cache map: the room is x 2972-2998, z 4371-4396). */
        val ROOM = CoordGrid(2985, 4383, 2)
        /** jewellery.tsv / the Wiki: the games necklace's Corporeal Beast landing, in copy B. */
        val NECKLACE_LAND = CoordGrid(2967, 4254, 2)
        val PASSAGE_B = CoordGrid(2971, 4254, 2)
        const val WIDE = 320
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
