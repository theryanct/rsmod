package org.rsmod.content.generic.locs.transports

import org.junit.jupiter.api.Assertions.assertTrue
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
 * The way into Neypotzli (the Moons of Peril's prison under Cam Torum) and back, from loc_transports_hand.tsv's
 * pmoon_telebox rows. On the booted server's real map: a player walks from the Civitas illa Fortis teleport's landing
 * to the surface entrance; every row's passage stands on its origin tile with a Pass-through op, lands on an open
 * tile, and from that landing a walk reaches the passage that leads back (every passage has its way back); and the way
 * from the surface to the Blue Moon's antechamber is walked passage by passage. Each walk is a route that ends in the
 * loc's reach, no fallback (printed). A second test clicks every row's passage and checks the landing.
 */
@Execution(ExecutionMode.SAME_THREAD)
class NeypotzliRouteTest {
    @Test
    fun GameTestState.`a player walks from the surface into neypotzli and every passage has its way back`() =
        runAdvancedGameTest { advanced ->
            val real = advanced.readOnly.collision
            val registry = advanced.readOnly.locRegistry
            val rows = rows()
            check(rows.size == ROWS) { "want $ROWS telebox rows in $HAND, found ${rows.size}" }
            val problems = ArrayList<String>()
            fun placed(at: CoordGrid, id: Int): BoundLocInfo? {
                val loc = registry.findAll(ZoneKey.from(at)).firstOrNull { it.coords == at && it.id == id }
                if (loc == null) {
                    val elsewhere =
                        (0..3).filter { lv -> registry.findAll(ZoneKey.from(CoordGrid(at.x, at.z, lv))).any { it.coords.x == at.x && it.coords.z == at.z && it.id == id } }
                    problems += "no loc $id at $at (on levels $elsewhere at that x,z)"
                    return null
                }
                return BoundLocInfo(loc, checkNotNull(cacheTypes.locs[loc.id]))
            }
            fun leg(what: String, from: CoordGrid, loc: BoundLocInfo, wide: Int = WIDE) {
                if (!walkable(real, from)) {
                    problems += "$what: start $from is blocked or unloaded"
                    return
                }
                val routes = RouteFinding(real, searchMapSize = wide, ringBufferSize = wide * wide)
                val route =
                    routes.findRoute(
                        level = from.level, srcX = from.x, srcZ = from.z, destX = loc.coords.x, destZ = loc.coords.z,
                        destWidth = loc.width, destLength = loc.length, locAngle = loc.angleId, locShape = loc.shapeId,
                        blockAccessFlags = loc.forceApproachFlags, moveNear = false, maxWaypoints = 400,
                    )
                val end = route.waypoints.lastOrNull()?.let { CoordGrid(it.x, it.z, from.level) } ?: from
                val ok = route.success && !route.alternative && reaches(real, end, loc)
                println("Neypotzli route, $what: $from -> ${loc.id} at ${loc.coords}: ${if (ok) "ok" else "FAILS"} ${route.waypoints.map { "${it.x},${it.z}" }}")
                if (!ok) {
                    // Where the walk gets to: the nearest tile the route finder can reach, for the report.
                    val near =
                        routes.findRoute(
                            level = from.level, srcX = from.x, srcZ = from.z, destX = loc.coords.x, destZ = loc.coords.z,
                            destWidth = loc.width, destLength = loc.length, locAngle = loc.angleId, locShape = loc.shapeId,
                            blockAccessFlags = loc.forceApproachFlags, moveNear = true, maxWaypoints = 400,
                        )
                    problems += "$what: $from -> ${loc.id} at ${loc.coords} (success=${route.success} alternative=${route.alternative}); gets as near as ${near.waypoints.lastOrNull()?.let { "${it.x},${it.z}" }}"
                }
            }
            // Every row: its passage is on the map with the op, and its landing is open.
            val locs = HashMap<Row, BoundLocInfo>()
            for (r in rows) {
                val loc = placed(r.origin, r.id) ?: continue
                val type = checkNotNull(cacheTypes.locs[r.id])
                if (type.op.none { it.equals(OP, ignoreCase = true) }) problems += "${r.name} at ${r.origin}: no $OP op (${type.op.toList()})"
                locs[r] = loc
                if (!walkable(real, r.dest)) problems += "${r.name} at ${r.origin} lands on ${r.dest}: blocked or unloaded"
            }
            // The surface: from the teleport's landing to the entrance.
            val surface = rows.single { it.origin == SURFACE }
            locs[surface]?.let { leg("the surface walk from the Civitas teleport", CIVITAS_LANDING, it, wide = SURFACE_WIDE) }
            // Every passage's way back: the row whose landing is by this row's passage, walked to from this row's landing.
            for (r in rows) {
                val back = rows.filter { it.dest.level == r.origin.level && it.dest.chebyshevDistance(r.origin) <= BACK_RADIUS && it.origin.level == r.dest.level }
                    .minByOrNull { it.origin.chebyshevDistance(r.dest) }
                if (back == null) {
                    problems += "${r.name} at ${r.origin}: no row leads back to it"
                    continue
                }
                val loc = locs[back] ?: continue
                leg("back from ${r.name} at ${r.origin}", r.dest, loc)
            }
            // The way in to the Blue Moon, passage by passage: each landing walks to the next passage.
            for ((from, to) in BLUE_WAY.zipWithNext()) {
                val a = rows.single { it.origin == from }
                val b = rows.single { it.origin == to }
                locs[b]?.let { leg("to the Blue Moon: ${a.origin} lands ${a.dest}, on to ${b.origin}", a.dest, it) }
            }
            check(problems.isEmpty()) { problems.joinToString("\n") }
        }

    @Test
    fun GameTestState.`every neypotzli passage takes the player to its landing`() =
        runGameTest(TransportFallback::class) {
            val bad = ArrayList<String>()
            for (r in rows()) {
                val landed = pass(r)
                if (landed != r.dest) bad += "${r.name} at ${r.origin}: landed on $landed, want ${r.dest}"
            }
            assertTrue(bad.isEmpty()) { bad.joinToString("\n") }
        }

    private fun GameTestScope.pass(r: Row): CoordGrid {
        val type = findLocTypes { it.id == r.id }.first()
        val slot = type.op.indexOfFirst { it.equals(OP, ignoreCase = true) } + 1
        check(slot in 1..5) { "${r.name} has no $OP op (ops=${type.op.toList()})" }
        allocZoneCollision(r.origin)
        val loc = placeMapLoc(r.origin, type, LocShape.CentrepieceStraight, LocAngle.West)
        val stand = r.origin.translateX(-1)
        allocZoneCollision(stand)
        allocZoneCollision(r.dest)
        player.teleport(stand)
        when (slot) {
            1 -> player.opLoc1(loc)
            2 -> player.opLoc2(loc)
            3 -> player.opLoc3(loc)
            4 -> player.opLoc4(loc)
            else -> player.opLoc5(loc)
        }
        var ticks = 0
        while (player.coords != r.dest && ticks < 10) {
            advance(ticks = 1)
            ticks++
        }
        return player.coords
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

    private data class Row(val id: Int, val origin: CoordGrid, val dest: CoordGrid, val name: String)

    private fun rows(): List<Row> {
        val text =
            checkNotNull(javaClass.classLoader.getResourceAsStream(HAND)) { "$HAND not found" }
                .bufferedReader()
                .use { it.readText() }
        return text.lines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.trimEnd('\r').split('\t') }
            .filter { it[0].toIntOrNull() in TELEBOXES && it[1] == OP }
            .map {
                Row(
                    id = it[0].toInt(),
                    origin = CoordGrid(it[2].toInt(), it[3].toInt(), it[4].toInt()),
                    dest = CoordGrid(it[5].toInt(), it[6].toInt(), it[7].toInt()),
                    name = it[10],
                )
            }
    }

    private companion object {
        const val HAND = "org/rsmod/content/generic/locs/transports/loc_transports_hand.tsv"
        const val OP = "Pass-through"
        /** pmoon_telebox, pmoon_telebox_diagonal, pmoon_telebox_3x3, pmoon_telebox_cave. */
        val TELEBOXES = 51375..51378
        const val ROWS = 28
        /** The surface entrance on the cache map (north of the Quetzal landing site by Cam Torum). */
        val SURFACE = CoordGrid(1435, 3129, 0)
        /** Civitas illa Fortis Teleport's landing (Wiki map: 1679-1684, 3131-3136). */
        val CIVITAS_LANDING = CoordGrid(1681, 3133, 0)
        /**
         * Surface -> Cam Torum's gate -> its north end -> the ruins' north-west corner -> the Earthbound Cavern ->
         * the Blue Moon's antechamber.
         */
        val BLUE_WAY =
            listOf(
                SURFACE,
                CoordGrid(1439, 9600, 1),
                CoordGrid(1421, 9650, 1),
                CoordGrid(1404, 9703, 0),
            )
        /** A row's landing is this close to the passage it leads back through. */
        const val BACK_RADIUS = 4
        const val WIDE = 320
        /** The teleport's landing to the surface entrance is ~250 tiles. */
        const val SURFACE_WIDE = 640
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
