package org.rsmod.content.generic.locs.transports

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.locs.scar.ScarHandholds
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The way to the Leviathan's island in the Scar (Wiki "The Leviathan": "proceed east of the Abyssal Rift towards Wizard
 * Persten's camp. A rowboat there can then be used to reach the island"): the Scar rows of `loc_transports_hand.tsv`.
 * The rows take a player where they say, and on the booted server's real map every landing walks on: the Catalytic
 * Guardian's landing to the stepping stones, past them to the camp's rowboat, the island's landing to its rowboat and to
 * the handholds; and each way back (the stones, the island's rowboat, the rift out to the Temple of the Eye). The
 * island's handholds are the Leviathan's arena's (content/quests LeviathanRouteTest climbs them); its DT2-only
 * north-eastern ones stay shut.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ScarRouteTest {
    @Test
    fun GameTestState.`the rift and both rowboats lead where the rows say`() =
        runGameTest(TransportFallback::class) {
            use("dt2_scar_rift", "Enter", RIFT, RIFT_SHAPE, SCAR_LANDING, TEMPLE)
            use("dt2_scar_boat_camp", "Travel", CAMP_BOAT, CAMP_BOAT_SHAPE, CAMP_SIDE, ISLAND_SIDE)
            use("dt2_scar_boat_island", "Travel", ISLAND_BOAT, ISLAND_BOAT_SHAPE, ISLAND_SIDE, CAMP_SIDE)
        }

    /**
     * Each bank is 2 tiles from its stone, with the edge between them blocked (cache map: dt2_scar_falloff1 at
     * 2030 and 2034), so the click must work from the bank: one click crosses both stones to the far bank.
     */
    @Test
    fun GameTestState.`a stepping stone clicked from either bank crosses to the other bank`() {
        val map = collision
        runGameTest(TransportFallback::class, BankStones::class) {
            val type = findLocTypes { it.internalName == "dt2_scar_entry_stepping_stone" }.first()
            for (tile in listOf(STONES_WEST_SIDE, STONE_WEST, STONE_EAST, STONES_EAST_SIDE)) allocZoneCollision(tile)
            val west = placeMapLoc(STONE_WEST, type, STONE_SHAPE.first, STONE_SHAPE.second)
            val east = placeMapLoc(STONE_EAST, type, STONE_SHAPE.first, STONE_SHAPE.second)
            for (x in listOf(2030, 2032, 2034)) map.add(x, 6430, 0, CollisionFlag.BLOCK_WALK)
            player.teleport(STONES_WEST_SIDE)
            player.opLoc1(west)
            advanceUntil({ player.coords == STONES_EAST_SIDE }, timeoutTicks = 8) {
                "the west bank's stone: at ${player.coords}, not on the east bank"
            }
            player.opLoc1(east)
            advanceUntil({ player.coords == STONES_WEST_SIDE }, timeoutTicks = 8) {
                "the east bank's stone: at ${player.coords}, not on the west bank"
            }
        }
    }

    @Test
    fun GameTestState.`the DT2-only handholds stay shut`() =
        runGameTest(TransportFallback::class, ScarHandholds::class) {
            for ((name, at, shape) in HANDHOLDS.filter { it.first.endsWith("exit") }) {
                val type = findLocTypes { it.internalName == name }.first()
                allocZoneCollision(at)
                val loc = placeMapLoc(at, type, shape.first, shape.second)
                val stand = at.translateX(-1)
                allocZoneCollision(stand)
                player.teleport(stand)
                player.opLoc1(loc)
                // advance() clears the captured messages every tick: look on each one.
                advanceUntil({ runCatching { assertMessageSent(ScarHandholds.SHUT) }.isSuccess }, timeoutTicks = 4) {
                    "$name: no '${ScarHandholds.SHUT}'"
                }
                assertEquals(stand, player.coords, "$name: the player was moved")
            }
        }

    @Test
    fun GameTestState.`the real map places the rift, the stones, the rowboats and the handholds as the rows assume`() =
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
    fun GameTestState.`every landing walks on to the next step and back`() =
        runAdvancedGameTest { advanced ->
            val real = advanced.readOnly.collision
            val routes = RouteFinding(real)
            val bad = ArrayList<String>()
            for (c in listOf(SCAR_LANDING, TEMPLE, STONES_WEST_SIDE, STONES_EAST_SIDE, CAMP_SIDE, ISLAND_SIDE, HANDHOLDS_OUTSIDE)) {
                if (!walkable(real, c)) bad += "$c is not walkable"
            }
            fun walk(what: String, from: CoordGrid, to: CoordGrid) {
                val route =
                    routes.findRoute(
                        level = from.level, srcX = from.x, srcZ = from.z, destX = to.x, destZ = to.z,
                        moveNear = false, maxWaypoints = 200,
                    )
                val end = route.waypoints.lastOrNull()
                val there = end != null && end.x == to.x && end.z == to.z || from == to
                if (!route.success || route.alternative || !there) bad += "$what: no walk from $from to $to"
            }
            // In: the guardian's landing -> the stones -> the camp's rowboat; the island -> the handholds.
            walk("the rift's landing to the stepping stones", SCAR_LANDING, STONES_WEST_SIDE)
            walk("past the stones to the camp's rowboat", STONES_EAST_SIDE, CAMP_SIDE)
            walk("the island's landing to the handholds", ISLAND_SIDE, HANDHOLDS_OUTSIDE)
            // Back: the handholds -> the island's rowboat; the camp -> the stones; the stones -> the rift.
            walk("the handholds back to the island's rowboat", HANDHOLDS_OUTSIDE, ISLAND_SIDE)
            walk("the camp back to the stepping stones", CAMP_SIDE, STONES_EAST_SIDE)
            walk("the stones back to the rift", STONES_WEST_SIDE, SCAR_LANDING)
            check(bad.isEmpty()) { "Scar route cut off:\n" + bad.joinToString("\n") }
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
        check(slot == 1) { "$name has no '$op' first op (ops=${type.op.toList()})" }
        allocZoneCollision(at)
        val loc = placeMapLoc(at, type, shape.first, shape.second)
        allocZoneCollision(stand)
        allocZoneCollision(expected)
        player.teleport(stand)
        player.opLoc1(loc)
        var ticks = 0
        while (player.coords != expected && ticks < 8) {
            advance(ticks = 1)
            ticks++
        }
        assertEquals(expected, player.coords, "$name '$op' at $at")
    }

    private fun walkable(map: CollisionFlagMap, c: CoordGrid): Boolean =
        map.isZoneAllocated(c.x, c.z, c.level) && map[c.x, c.z, c.level] and BLOCKING == 0

    private companion object {
        /** Cache map placements (loc, tile, shape and angle). */
        val RIFT = CoordGrid(2011, 6432, 0)
        val STONE_WEST = CoordGrid(2031, 6430, 0)
        val STONE_EAST = CoordGrid(2033, 6430, 0)
        val CAMP_BOAT = CoordGrid(2065, 6435, 0)
        val ISLAND_BOAT = CoordGrid(2065, 6371, 0)
        val RIFT_SHAPE = LocShape.CentrepieceStraight to LocAngle.North
        val STONE_SHAPE = LocShape.GroundDecor to LocAngle.South
        val CAMP_BOAT_SHAPE = LocShape.CentrepieceStraight to LocAngle.East
        val ISLAND_BOAT_SHAPE = LocShape.CentrepieceStraight to LocAngle.South
        val HANDHOLDS =
            listOf(
                Triple("leviathan_wall_climb_quest", CoordGrid(2070, 6368, 0), LocShape.CentrepieceStraight to LocAngle.West),
                Triple("leviathan_wall_climb_quest_exit", CoordGrid(2091, 6380, 0), LocShape.CentrepieceStraight to LocAngle.East),
            )
        /** dt2_scar_rift, dt2_scar_entry_stepping_stone (twice), the two rowboats, both handholds. */
        val MAP_LOCS =
            listOf(
                Triple(49204, RIFT, RIFT_SHAPE),
                Triple(49209, STONE_WEST, STONE_SHAPE),
                Triple(49209, STONE_EAST, STONE_SHAPE),
                Triple(49212, CAMP_BOAT, CAMP_BOAT_SHAPE),
                Triple(49213, ISLAND_BOAT, ISLAND_BOAT_SHAPE),
            ) + HANDHOLDS.map { (name, at, shape) -> Triple(if (name.endsWith("exit")) 47594 else 47593, at, shape) }
        /** The rows' tiles. */
        val SCAR_LANDING = CoordGrid(2012, 6435, 0)
        val TEMPLE = CoordGrid(3613, 9472, 0)
        val STONES_WEST_SIDE = CoordGrid(2029, 6430, 0)
        val STONES_EAST_SIDE = CoordGrid(2035, 6430, 0)
        val CAMP_SIDE = CoordGrid(2064, 6436, 0)
        val ISLAND_SIDE = CoordGrid(2066, 6370, 0)
        /** West of the handholds, where a player climbs them from the island. */
        val HANDHOLDS_OUTSIDE = CoordGrid(2069, 6368, 0)
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
