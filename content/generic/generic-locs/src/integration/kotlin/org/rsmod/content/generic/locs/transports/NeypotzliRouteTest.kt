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
 * The way into Neypotzli (the Moons of Peril's prison under Cam Torum) and back: its pmoon_telebox passages, served by
 * loc_transports.tsv's generated rows and loc_transports_hand.tsv's, read together as TransportFallback reads them (a
 * row serves a passage of its loc within six tiles of its origin). On the booted server's real map:
 * - every passage on the cache map ([PASSAGES]) stands where it is listed, with a Pass-through op, and has rows that all
 *   land on one open tile; every row serves a listed passage; the rows number [ROWS] over both files;
 * - a player walks from the Civitas illa Fortis teleport's landing to the surface entrance;
 * - from every passage's landing a walk reaches the passage that leads back;
 * - the way to the Blue Moon's antechamber is walked passage by passage.
 * Each walk is a route that ends in the loc's reach, no fallback (printed). The quests module's NeypotzliPassagesTest
 * clicks every passage from where a player stands, with every live script.
 */
@Execution(ExecutionMode.SAME_THREAD)
class NeypotzliRouteTest {
    @Test
    fun GameTestState.`a player walks from the surface into neypotzli and every passage has its way back`() =
        runAdvancedGameTest { advanced ->
            val real = advanced.readOnly.collision
            val registry = advanced.readOnly.locRegistry
            val rows = rows()
            val problems = ArrayList<String>()
            if (rows.size != ROWS) problems += "want $ROWS telebox rows over both files, found ${rows.size}"
            fun leg(what: String, from: CoordGrid, loc: BoundLocInfo, wide: Int = WIDE) {
                if (!walkable(real, from)) {
                    problems += "$what: start $from is blocked or unloaded"
                    return
                }
                val routes = RouteFinding(real, searchMapSize = wide, ringBufferSize = wide * wide)
                fun route(near: Boolean) =
                    routes.findRoute(
                        level = from.level, srcX = from.x, srcZ = from.z, destX = loc.coords.x, destZ = loc.coords.z,
                        destWidth = loc.width, destLength = loc.length, locAngle = loc.angleId, locShape = loc.shapeId,
                        blockAccessFlags = loc.forceApproachFlags, moveNear = near, maxWaypoints = 400,
                    )
                val route = route(near = false)
                val end = route.waypoints.lastOrNull()?.let { CoordGrid(it.x, it.z, from.level) } ?: from
                val ok = route.success && !route.alternative && reaches(real, end, loc)
                println("Neypotzli route, $what: $from -> ${loc.id} at ${loc.coords}: ${if (ok) "ok" else "FAILS"} ${route.waypoints.map { "${it.x},${it.z}" }}")
                if (!ok) {
                    val near = route(near = true).waypoints.lastOrNull()?.let { "${it.x},${it.z}" }
                    problems += "$what: $from -> ${loc.id} at ${loc.coords} (success=${route.success} alternative=${route.alternative}); gets as near as $near"
                }
            }
            // Every passage: on the map with the op, served by rows that agree on one open landing.
            val placed = HashMap<CoordGrid, BoundLocInfo>()
            val lands = HashMap<CoordGrid, CoordGrid>()
            for ((id, at) in PASSAGES) {
                val loc = registry.findAll(ZoneKey.from(at)).firstOrNull { it.coords == at && it.id == id }
                if (loc == null) {
                    problems += "no loc $id at $at"
                    continue
                }
                val type = checkNotNull(cacheTypes.locs[id])
                if (type.op.none { it.equals(OP, ignoreCase = true) }) problems += "$id at $at: no $OP op (${type.op.toList()})"
                placed[at] = BoundLocInfo(loc, type)
                val dests = rows.filter { serves(it, id, at) }.map { it.dest }.toSet()
                when {
                    dests.isEmpty() -> problems += "$id at $at: no row serves it"
                    dests.size > 1 -> problems += "$id at $at: its rows land on different tiles, by where the player stands: $dests"
                    !walkable(real, dests.single()) -> problems += "$id at $at lands on ${dests.single()}: blocked or unloaded"
                    else -> lands[at] = dests.single()
                }
            }
            for (r in rows) if (PASSAGES.none { (id, at) -> serves(r, id, at) }) problems += "row ${r.id} at ${r.origin} serves no listed passage"
            // The surface: from the teleport's landing to the entrance.
            placed[SURFACE]?.let { leg("the surface walk from the Civitas teleport", CIVITAS_LANDING, it, wide = SURFACE_WIDE) }
            // Every passage's way back: the passage whose landing is beside this one, walked to from this one's landing.
            for ((_, at) in PASSAGES) {
                val land = lands[at] ?: continue
                val back =
                    PASSAGES.map { it.second }
                        .filter { b -> b.level == land.level && lands[b]?.let { it.level == at.level && it.chebyshevDistance(at) <= BACK_RADIUS } == true }
                        .minByOrNull { it.chebyshevDistance(land) }
                if (back == null) {
                    problems += "$at: no passage leads back to it from $land"
                    continue
                }
                placed[back]?.let { leg("back from $at (landing $land)", land, it) }
            }
            // The way in to the Blue Moon, passage by passage: each landing walks to the next passage.
            for ((a, b) in BLUE_WAY.zipWithNext()) {
                val land = lands[a] ?: continue
                placed[b]?.let { leg("to the Blue Moon: $a lands $land, on to $b", land, it) }
            }
            check(problems.isEmpty()) { problems.joinToString("\n") }
        }

    private fun serves(r: Row, id: Int, at: CoordGrid): Boolean =
        r.id == id && r.origin.level == at.level && r.origin.chebyshevDistance(at) <= ORIGIN_RADIUS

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

    private data class Row(val id: Int, val origin: CoordGrid, val dest: CoordGrid)

    /** The telebox rows of both files TransportFallback reads them from. */
    private fun rows(): List<Row> =
        FILES.flatMap { file ->
            val text =
                checkNotNull(javaClass.classLoader.getResourceAsStream(file)) { "$file not found" }
                    .bufferedReader()
                    .use { it.readText() }
            text.lines()
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .map { it.trimEnd('\r').split('\t') }
                .filter { it[0].toIntOrNull() in TELEBOXES && it[1] == OP }
                .map {
                    Row(
                        id = it[0].toInt(),
                        origin = CoordGrid(it[2].toInt(), it[3].toInt(), it[4].toInt()),
                        dest = CoordGrid(it[5].toInt(), it[6].toInt(), it[7].toInt()),
                    )
                }
        }

    private companion object {
        val FILES =
            listOf(
                "org/rsmod/content/generic/locs/transports/loc_transports.tsv",
                "org/rsmod/content/generic/locs/transports/loc_transports_hand.tsv",
            )
        const val OP = "Pass-through"
        /** pmoon_telebox, pmoon_telebox_diagonal, pmoon_telebox_3x3, pmoon_telebox_cave. */
        val TELEBOXES = 51375..51378
        /** 43 generated, 11 by hand. */
        const val ROWS = 54
        /** TransportFallback: a row serves a loc this close to its origin. */
        const val ORIGIN_RADIUS = 6
        /** The surface entrance on the cache map (north of Cam Torum's Quetzal landing site). */
        val SURFACE = CoordGrid(1435, 3129, 0)
        /**
         * Every placed pmoon_telebox* (loc id, its tile at its server level, from the cache map) but the south-east
         * corner's pair, which the Wiki doesn't have (loc_transports_hand.tsv).
         */
        val PASSAGES: List<Pair<Int, CoordGrid>> =
            listOf(
                51375 to SURFACE,
                51375 to CoordGrid(1439, 9507, 1),
                51375 to CoordGrid(1439, 9600, 1),
                51377 to CoordGrid(1439, 9612, 1),
                51376 to CoordGrid(1421, 9613, 1),
                51375 to CoordGrid(1388, 9576, 0),
                51376 to CoordGrid(1421, 9650, 1),
                51375 to CoordGrid(1404, 9716, 0),
                51376 to CoordGrid(1458, 9650, 1),
                51375 to CoordGrid(1480, 9667, 0),
                51375 to CoordGrid(1345, 9590, 0),
                51377 to CoordGrid(1373, 9664, 0),
                51378 to CoordGrid(1521, 9720, 0),
                51378 to CoordGrid(1389, 9674, 0),
                51377 to CoordGrid(1527, 9670, 0),
                51377 to CoordGrid(1512, 9597, 0),
                51377 to CoordGrid(1512, 9560, 0),
                51375 to CoordGrid(1354, 9536, 0),
                51375 to CoordGrid(1356, 9536, 0),
                51375 to CoordGrid(1388, 9589, 0),
                51375 to CoordGrid(1388, 9591, 0),
                51377 to CoordGrid(1419, 9631, 0),
                51377 to CoordGrid(1404, 9703, 0),
                51377 to CoordGrid(1439, 9650, 0),
                51375 to CoordGrid(1509, 9673, 0),
                51377 to CoordGrid(1458, 9631, 0),
            )
        /** Civitas illa Fortis Teleport's landing (Wiki map: 1679-1684, 3131-3136). */
        val CIVITAS_LANDING = CoordGrid(1681, 3133, 0)
        /**
         * Surface -> Cam Torum's gate -> its north end -> the ruins' north-west corner -> the Earthbound Cavern ->
         * the Blue Moon's antechamber.
         */
        val BLUE_WAY = listOf(SURFACE, CoordGrid(1439, 9600, 1), CoordGrid(1421, 9650, 1), CoordGrid(1404, 9703, 0))
        /** A passage's landing is this close to the passage that leads back. */
        const val BACK_RADIUS = 4
        const val WIDE = 320
        /** The teleport's landing to the surface entrance is ~250 tiles. */
        const val SURFACE_WIDE = 640
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
