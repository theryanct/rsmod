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
 * The way to the Corporeal Beast and back, on the booted server's real map. The cache has two copies of his lair (level
 * 2): the Wiki's public one at z 4254 (his LocLine 2993,4254; the games necklace's 2967,4254; the ironman brazier in its
 * lobby) and the ironman-only one at z 4382 (Shortest Path's cave rows land there, the boss arena's entry, specs/corporeal_beast.toml,
 * sends the cave to the public copy instead; quests CorporealBeastRouteTest clicks it). From the Wilderness east of Ferox Enclave to the cave entrance (678); its landing in the lobby
 * walks to the passage (677, 3 wide by 5 long, x 2971-2973) and to the cave exit (679); the passage's Go-through lands
 * on its other side's middle tile; from inside his room the passage is reached again; the exit lands beside the
 * entrance, which is reached again. Each walk is a route that ends in the loc's reach, no fallback (printed).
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
            leg("in: east of Ferox Enclave to the cave entrance", FEROX, CAVE, CAVE_ID)
            leg("in: the cave's lobby landing (and the games necklace's) to the passage", LOBBY_LAND, PASSAGE, PASSAGE_ID)
            leg("in: the games necklace's landing to the passage", NECKLACE_LAND, PASSAGE, PASSAGE_ID)
            for (land in listOf(ROOM_LAND, OUT_LAND)) if (!walkable(real, land)) problems += "the passage lands on $land: blocked"
            leg("out: the passage's room-side landing back to the passage", ROOM_LAND, PASSAGE, PASSAGE_ID)
            leg("out: deep in his room to the passage", ROOM, PASSAGE, PASSAGE_ID)
            leg("out: the passage's lobby-side landing to the cave exit", OUT_LAND, CAVE_EXIT, CAVE_EXIT_ID)
            leg("back: the surface landing to the cave entrance", SURFACE_LAND, CAVE, CAVE_ID)
            // The ironman copy (z + 128): its passage has the same two hand rows, so whoever stands there gets through.
            for (land in listOf(IRON_ROOM_LAND, IRON_OUT_LAND)) if (!walkable(real, land)) problems += "the ironman passage lands on $land: blocked"
            leg("ironman copy: the passage's lobby-side landing to its passage", IRON_OUT_LAND, IRON_PASSAGE, PASSAGE_ID)
            leg("ironman copy: the passage's room-side landing to its passage", IRON_ROOM_LAND, IRON_PASSAGE, PASSAGE_ID)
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
        /** The arena's entry: Enter lands here (the public copy, where Shortest Path's ironman row lands in its copy), Exit on [SURFACE_LAND]. */
        val LOBBY_LAND = CoordGrid(2964, 4254, 2)
        val SURFACE_LAND = CoordGrid(3206, 3681, 0)
        val CAVE_EXIT = CoordGrid(2963, 4254, 2)
        val PASSAGE = CoordGrid(2971, 4254, 2)
        /** specs/corporeal_beast.toml: the passage's landings, the middle tile of each side (CI 51218345563: its reach tiles are x 2970 and 2974, z 4254-4258). */
        val ROOM_LAND = CoordGrid(2974, 4256, 2)
        val OUT_LAND = CoordGrid(2970, 4256, 2)
        /** A tile deep in his room (the cache map: the room is x 2972-2998, z 4243-4268). */
        val ROOM = CoordGrid(2990, 4256, 2)
        /** jewellery.tsv / the Wiki: the games necklace's Corporeal Beast landing. */
        val NECKLACE_LAND = CoordGrid(2967, 4254, 2)
        /** The ironman copy's passage (op_new placed 677 at 2971,4382) and its landings, the public ones 128 north. */
        val IRON_PASSAGE = CoordGrid(2971, 4382, 2)
        val IRON_ROOM_LAND = CoordGrid(2974, 4384, 2)
        val IRON_OUT_LAND = CoordGrid(2970, 4384, 2)
        const val WIDE = 320
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
