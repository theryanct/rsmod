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
 * The way to Amoxliatl and back, on the booted server's real map (bosses specs/amoxliatl.toml): the Tower of
 * Ascension's temple entrance lands on the ruins' top floor (loc_transports_hand.tsv), which walks to the chain down;
 * the chain lands on the bottom floor, which walks to her door; the door's Pass-through lands in her chamber. Out: her
 * barrier lands by the door (also the safe_logout tile), which walks back to the chain up; the chain lands on the top
 * floor, which walks to the temple exit. Each walk is a route that ends in the loc's reach, no fallback (printed).
 */
@Execution(ExecutionMode.SAME_THREAD)
class AmoxliatlRouteTest {
    @Test
    fun GameTestState.`a player walks to amoxliatl's door and back out on the real map`() =
        runAdvancedGameTest { advanced ->
            val real = advanced.readOnly.collision
            val registry = advanced.readOnly.locRegistry
            val routes = RouteFinding(real, searchMapSize = WIDE, ringBufferSize = WIDE * WIDE)
            val rows = rows()
            fun row(name: String) = rows.firstOrNull { it.last() == name } ?: error("no $name row in $HAND")
            fun dest(r: List<String>) = CoordGrid(r[5].toInt(), r[6].toInt(), r[7].toInt())
            fun placed(at: CoordGrid): BoundLocInfo {
                val here = registry.findAll(ZoneKey.from(at)).filter { it.coords == at }.toList()
                // The centrepiece if there is one (the chain, a 2x2), else what stands there (a wall-shaped door).
                val loc = (here.firstOrNull { it.layer == CENTREPIECE_LAYER } ?: here.firstOrNull { cacheTypes.locs[it.id]?.let { t -> t.multiLoc.isNotEmpty() || t.op.any { o -> o != null } } == true })
                    ?: error("no loc at $at: ${registry.findAll(ZoneKey.from(at)).filter { it.coords == at }.map { it.id }.toList()}")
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
                println("Amoxliatl route, $what: $from -> ${loc.id} at $at: ${if (ok) "ok" else "FAILS"} ${route.waypoints.map { "${it.x},${it.z}" }}")
                if (!ok) problems += "$what: $from -> ${loc.id} at $at (success=${route.success} alternative=${route.alternative}); ${near(real, loc)}"
            }
            val entrance = dest(row("tapoyauik_temple_entrance"))
            val top = dest(row("tapoyauik_post_quest_shortcut_bottom_clear"))
            val bottom = dest(row("tapoyauik_post_quest_shortcut_top"))
            leg("in: the temple entrance's landing to the chain down", entrance, CHAIN_TOP)
            leg("in: the chain's bottom landing to her door", bottom, DOOR)
            if (!walkable(real, ENTRY_LAND)) problems += "the door's Pass-through lands on $ENTRY_LAND: blocked"
            leg("out: her barrier's landing (and safe_logout) to the chain up", EXIT_LAND, CHAIN)
            leg("out: the chain's top landing to the temple exit", top, TEMPLE_EXIT)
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

    private fun rows(): List<List<String>> {
        val text =
            checkNotNull(javaClass.classLoader.getResourceAsStream(HAND)) { "$HAND not found" }
                .bufferedReader()
                .use { it.readText() }
        return text.lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t') }
    }

    private companion object {
        const val HAND = "org/rsmod/content/generic/locs/transports/loc_transports_hand.tsv"
        /** The chain (2x2) on the bottom floor; its top is the same tile on level 2. */
        val CHAIN = CoordGrid(1670, 9631, 0)
        val CHAIN_TOP = CoordGrid(1670, 9631, 2)
        /** specs/amoxliatl.toml: her door (a stand-in on the real door), its entry land, her barriers' exit land. */
        val DOOR = CoordGrid(1601, 9630, 0)
        val ENTRY_LAND = CoordGrid(1376, 4511, 0)
        val EXIT_LAND = CoordGrid(1602, 9630, 0)
        /** tapoyauik_temple_exit (the cache map). */
        val TEMPLE_EXIT = CoordGrid(1693, 9630, 2)
        const val CENTREPIECE_LAYER = 2
        const val WIDE = 320
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
