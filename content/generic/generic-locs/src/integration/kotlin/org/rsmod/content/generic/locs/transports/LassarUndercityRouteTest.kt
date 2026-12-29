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
 * The way to the Whisperer (rsmod-backlog#402; Wiki "The Whisperer": "The undercity is accessible from the sinkhole
 * north-west of Ruins of Camdozaal"; her cathedral's floor and lobby from CI 52432344696). Down: the entry rock's
 * Climb-rope child (a DT2 stand-in, bosses specs/whisperer.toml stand_ins; this module's loc_transports_hand.tsv row).
 * Up: the undercity's rope (dt2_lassar_exit, loc_transports.tsv). The clicks take a player each way; on the booted
 * server's real map the rope's landing walks to her lobby and floor and back to the rope, in the real realm and its
 * twin 256 tiles west (the Shadow Realm's cathedral).
 */
@Execution(ExecutionMode.SAME_THREAD)
class LassarUndercityRouteTest {
    @Test
    fun GameTestState.`the sinkhole rope goes down and the undercity rope comes back up`() {
        val map = collision
        runGameTest(TransportFallback::class) {
            use(map, "dt2_lassar_entry_rock_rope", "Climb-rope", ROCK, ROCK_SHAPE, ROCK_STAND, UNDER)
            use(map, "dt2_lassar_exit", "Climb-up", ROPE, ROPE_SHAPE, UNDER, ROCK_STAND)
        }
    }

    @Test
    fun GameTestState.`the real map places the rock and the rope as the rows assume`() =
        runAdvancedGameTest { advanced ->
            val registry = advanced.readOnly.locRegistry
            val real = advanced.readOnly.collision
            val bad = ArrayList<String>()
            for ((id, at, shape) in MAP_LOCS) {
                val here = registry.findAll(ZoneKey.from(at)).filter { it.coords == at }.toList()
                if (here.none { it.id == id && it.shape == shape.first && it.angle == shape.second }) {
                    bad += "loc $id is not at $at as $shape: ${here.map { "${it.id} ${it.shape}/${it.angle}" }}"
                }
            }
            for (c in listOf(ROCK_STAND, UNDER, LOBBY, FLOOR, twin(LOBBY), twin(FLOOR))) {
                if (!walkable(real, c)) bad += "$c is not walkable"
            }
            // The rock on the real map: its tiles' flags and whether its south tile reaches it.
            for (dz in -1..1) for (dx in -1..1) {
                val c = ROCK.translate(dx, dz)
                println("LASSAR-REAL flags ${c.x},${c.z} = ${real[c.x, c.z, c.level]}")
            }
            val reach =
                RouteFinding(real).findRoute(
                    level = 0, srcX = ROCK_STAND.x, srcZ = ROCK_STAND.z, destX = ROCK.x, destZ = ROCK.z,
                    locShape = ROCK_SHAPE.first.id, locAngle = ROCK_SHAPE.second.id, moveNear = false,
                )
            println("LASSAR-REAL rock from $ROCK_STAND: success=${reach.success} alt=${reach.alternative} ${reach.waypoints}")
            check(bad.isEmpty()) { bad.joinToString("\n") }
        }

    @Test
    fun GameTestState.`from the rope a player walks to her and back, in both realms`() =
        runAdvancedGameTest { advanced ->
            val real = advanced.readOnly.collision
            val routes = RouteFinding(real, searchMapSize = WIDE, ringBufferSize = WIDE * WIDE)
            val bad = ArrayList<String>()
            fun leg(what: String, from: CoordGrid, to: CoordGrid) {
                val w = walk(routes, from, to)
                println("LASSAR $what $from -> $to: ${if (w.reached) "reached" else "stopped at ${w.end}"}; ${w.legs}")
                if (!w.reached) bad += "$what: $from -> $to stopped at ${w.end}"
            }
            leg("rope to the lobby", UNDER, LOBBY)
            leg("lobby to her floor", LOBBY, FLOOR)
            leg("her floor to the lobby", FLOOR, LOBBY)
            leg("lobby to the rope", LOBBY, UNDER)
            leg("twin lobby to the twin floor", twin(LOBBY), twin(FLOOR))
            leg("twin floor to the twin lobby", twin(FLOOR), twin(LOBBY))
            check(bad.isEmpty()) { "The way to the Whisperer is cut off:\n" + bad.joinToString("\n") }
        }

    private fun GameTestScope.use(
        map: CollisionFlagMap,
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
        // CI 52444320564: CANT-REACH from the rock's south tile. Print what the route sees.
        for (dz in -1..1) {
            val c = at.translate(0, dz)
            println("LASSAR-REACH $name flags ${c.x},${c.z} = ${map[c.x, c.z, c.level]}")
        }
        val route =
            RouteFinding(map).findRoute(
                level = stand.level, srcX = stand.x, srcZ = stand.z, destX = at.x, destZ = at.z,
                locShape = shape.first.id, locAngle = shape.second.id, moveNear = false,
            )
        println("LASSAR-REACH $name route from $stand: success=${route.success} alt=${route.alternative} ${route.waypoints}")
        when (slot) {
            1 -> player.opLoc1(loc)
            2 -> player.opLoc2(loc)
            else -> player.opLoc3(loc)
        }
        var ticks = 0
        while (player.coords != expected && ticks < 8) {
            advance(ticks = 1)
            ticks++
        }
        assertEquals(expected, player.coords, "$name '$op' at $at")
    }

    private data class Walk(val reached: Boolean, val end: CoordGrid, val legs: List<String>)

    /** [from] to [to] in legs of at most [LEGS] tiles each way; a leg that gets no nearer stops the walk. */
    private fun walk(routes: RouteFinding, from: CoordGrid, to: CoordGrid): Walk {
        var at = from
        val legs = ArrayList<String>()
        repeat(MAX_LEGS) {
            if (at == to) return Walk(true, at, legs)
            var next: CoordGrid? = null
            for (leg in LEGS) {
                val dest = CoordGrid(at.x + (to.x - at.x).coerceIn(-leg, leg), at.z + (to.z - at.z).coerceIn(-leg, leg), at.level)
                val route = routes.findRoute(level = at.level, srcX = at.x, srcZ = at.z, destX = dest.x, destZ = dest.z, moveNear = true, maxWaypoints = 400)
                val end = route.waypoints.lastOrNull()?.let { CoordGrid(it.x, it.z, at.level) } ?: at
                val nearer = route.success && dist(end, to) < dist(at, to)
                legs += "$leg->${dest.x},${dest.z} ${if (route.success) "ok" else "fail"} end ${end.x},${end.z}"
                if (nearer) {
                    next = end
                    break
                }
            }
            at = next ?: return Walk(false, at, legs)
        }
        return Walk(at == to, at, legs)
    }

    private fun dist(a: CoordGrid, b: CoordGrid): Int = maxOf(kotlin.math.abs(a.x - b.x), kotlin.math.abs(a.z - b.z))

    private fun walkable(map: CollisionFlagMap, c: CoordGrid): Boolean =
        map.isZoneAllocated(c.x, c.z, c.level) && map[c.x, c.z, c.level] and BLOCKING == 0

    private fun twin(c: CoordGrid): CoordGrid = c.translate(TWIN_DX, 0)

    private companion object {
        /** The cache map (CI 52432344696): the entry rock (dt2_lassar_entry_rock, a wall shape facing north). */
        val ROCK = CoordGrid(2922, 5827, 0)
        val ROCK_SHAPE = LocShape.WallStraight to LocAngle.North
        /** Where Climb-rope starts and the undercity rope lands (loc_transports.tsv: dt2_lassar_exit -> 2922,5826). */
        val ROCK_STAND = CoordGrid(2922, 5826, 0)
        /** The undercity rope (dt2_lassar_exit) and the tile its Climb-up starts from, Climb-rope's landing. */
        val ROPE = CoordGrid(2587, 6436, 0)
        val ROPE_SHAPE = LocShape.CentrepieceStraight to LocAngle.West
        val UNDER = CoordGrid(2587, 6435, 0)
        /** Bosses specs/whisperer.toml: the lobby (safe_logout) and a floor tile south of the line (CI 52432344696). */
        val LOBBY = CoordGrid(2656, 6390, 0)
        val FLOOR = CoordGrid(2656, 6372, 0)
        const val TWIN_DX = -256
        /** loc.sym: dt2_lassar_entry_rock (the multiloc the stand-in swaps), dt2_lassar_exit. */
        val MAP_LOCS = listOf(Triple(49477, ROCK, ROCK_SHAPE), Triple(48198, ROPE, ROPE_SHAPE))
        const val WIDE = 256
        val LEGS = listOf(60, 30, 15, 8)
        const val MAX_LEGS = 40
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
