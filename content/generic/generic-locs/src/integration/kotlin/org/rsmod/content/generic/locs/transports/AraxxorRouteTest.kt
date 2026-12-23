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
 * The way to Araxxor and back, on the booted server's real map (bosses specs/araxxor.toml): the Morytania Spider
 * Cave's entrance lands inside (loc_transports.tsv), which walks to the boss tunnel; its Squeeze-through lands in his
 * chamber, which walks to the chamber's tunnel; that one lands back by the boss tunnel (also the safe_logout tile),
 * which walks to the cave exit. Each walk is a route that ends in the loc's reach, no fallback (printed).
 */
@Execution(ExecutionMode.SAME_THREAD)
class AraxxorRouteTest {
    @Test
    fun GameTestState.`a player walks to araxxor's tunnel and back out on the real map`() =
        runAdvancedGameTest { advanced ->
            val real = advanced.readOnly.collision
            val registry = advanced.readOnly.locRegistry
            val routes = RouteFinding(real, searchMapSize = WIDE, ringBufferSize = WIDE * WIDE)
            val rows = rows(GENERATED)
            fun row(id: Int, op: String) = rows.firstOrNull { it[0] == id.toString() && it[1] == op } ?: error("no $id $op row in $GENERATED")
            fun dest(r: List<String>) = CoordGrid(r[5].toInt(), r[6].toInt(), r[7].toInt())
            fun placed(at: CoordGrid): BoundLocInfo {
                val here = registry.findAll(ZoneKey.from(at)).filter { it.coords == at }.toList()
                val loc = here.firstOrNull { cacheTypes.locs[it.id]?.let { t -> t.multiLoc.isNotEmpty() || t.op.any { o -> o != null } } == true }
                    ?: error("no loc at $at: ${here.map { it.id }}")
                return BoundLocInfo(loc, checkNotNull(cacheTypes.locs[loc.id]))
            }
            val problems = ArrayList<String>()
            fun leg(what: String, from: CoordGrid, at: CoordGrid) {
                if (!walkable(real, from)) {
                    problems += "$what: start $from is blocked or unloaded"
                    return
                }
                val loc = placed(at)
                val route =
                    routes.findRoute(
                        level = from.level, srcX = from.x, srcZ = from.z, destX = loc.coords.x, destZ = loc.coords.z,
                        destWidth = loc.width, destLength = loc.length, locAngle = loc.angleId, locShape = loc.shapeId,
                        blockAccessFlags = loc.forceApproachFlags, moveNear = false, maxWaypoints = 400,
                    )
                val end = route.waypoints.lastOrNull()?.let { CoordGrid(it.x, it.z, from.level) } ?: from
                val ok = route.success && !route.alternative && reaches(real, end, loc)
                println("Araxxor route, $what: $from -> ${loc.id} at $at: ${if (ok) "ok" else "FAILS"} ${route.waypoints.map { "${it.x},${it.z}" }}")
                if (!ok) problems += "$what: $from -> ${loc.id} at $at (success=${route.success} alternative=${route.alternative}); ${near(real, loc)}"
            }
            val inside = dest(row(CAVE_ENTRANCE, "Enter"))
            leg("in: the cave entrance's landing to the boss tunnel", inside, BOSS_TUNNEL)
            if (!walkable(real, ENTRY_LAND)) problems += "the boss tunnel lands on $ENTRY_LAND: blocked"
            leg("in: the entry landing to the chamber's tunnel (the way out)", ENTRY_LAND, CHAMBER_TUNNEL)
            leg("out: the chamber tunnel's landing (and safe_logout) to the cave exit", EXIT_LAND, CAVE_EXIT)
            leg("out: the exit landing back to the boss tunnel", EXIT_LAND, BOSS_TUNNEL)
            // The cave's web tunnels (loc_transports_hand.tsv): each row's origin reaches its end, and lands on a
            // walkable tile from which the other end is reached (so it goes both ways).
            val hand = rows(HAND)
            for ((end, other) in WEB_TUNNELS) {
                val shown = cacheTypes.locs[checkNotNull(cacheTypes.locs[placed(end).id]).multiLoc[0].toInt() and 0xFFFF]
                val row = hand.filter { it[0] == shown?.id.toString() && it[1] == "Squeeze-through" }
                    .firstOrNull { CoordGrid(it[2].toInt(), it[3].toInt(), it[4].toInt()).chebyshevDistance(end) <= 6 }
                if (row == null) {
                    problems += "web tunnel at $end (${shown?.internalName}): no Squeeze-through row in $HAND"
                    continue
                }
                val origin = CoordGrid(row[2].toInt(), row[3].toInt(), row[4].toInt())
                leg("web tunnel at $end, in", origin, end)
                leg("web tunnel at $end, back from its landing", dest(row), other)
            }
            check(problems.isEmpty()) { problems.joinToString("\n") }
        }

    /** For a failure: the walkable tiles within 3 of [loc] that the game's reach check takes. */
    private fun near(map: CollisionFlagMap, loc: BoundLocInfo): String {
        val tiles = ArrayList<CoordGrid>()
        for (dx in -3..(loc.width + 2)) for (dz in -3..(loc.length + 2)) {
            val t = loc.coords.translate(dx, dz)
            if (walkable(map, t) && reaches(map, t, loc)) tiles += t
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

    private fun rows(file: String): List<List<String>> {
        val text =
            checkNotNull(javaClass.classLoader.getResourceAsStream(file)) { "$file not found" }
                .bufferedReader()
                .use { it.readText() }
        return text.lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t') }
    }

    private companion object {
        const val GENERATED = "org/rsmod/content/generic/locs/transports/loc_transports.tsv"
        const val HAND = "org/rsmod/content/generic/locs/transports/loc_transports_hand.tsv"
        /** The web tunnels' ends (the cache map), each with the other end of its tunnel. */
        val WEB_TUNNELS =
            listOf(
                CoordGrid(3678, 9819, 0) to CoordGrid(3681, 9819, 0),
                CoordGrid(3681, 9819, 0) to CoordGrid(3678, 9819, 0),
                CoordGrid(3690, 9836, 0) to CoordGrid(3693, 9836, 0),
                CoordGrid(3693, 9836, 0) to CoordGrid(3690, 9836, 0),
                CoordGrid(3677, 9843, 0) to CoordGrid(3677, 9846, 0),
                CoordGrid(3677, 9846, 0) to CoordGrid(3677, 9843, 0),
            )
        /** araxxor_cave_entry (Enter) and araxxor_cave_exit, the cache map. */
        const val CAVE_ENTRANCE = 42594
        val CAVE_EXIT = CoordGrid(3678, 9795, 0)
        /** specs/araxxor.toml: the boss tunnel and the chamber's tunnel (stand-ins on these locs), their lands. */
        val BOSS_TUNNEL = CoordGrid(3655, 9814, 0)
        val CHAMBER_TUNNEL = CoordGrid(3648, 9814, 0)
        val ENTRY_LAND = CoordGrid(3647, 9814, 0)
        val EXIT_LAND = CoordGrid(3658, 9814, 0)
        const val WIDE = 320
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
