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
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Ape Atoll's two bamboo watchtowers west of Marim (Monkey Madness I: up the west one, over the bamboo bridge, down the
 * east one to Kruk; Wiki "Monkey Madness I"). The ladders' tops had no Climb-down row, so nobody came down to Kruk. The
 * rows are in `loc_transports_hand.tsv`; the locs and tiles are the cache map's.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ApeAtollWatchtowersTest {
    @Test
    fun GameTestState.`up either tower and down again`() =
        runGameTest(TransportFallback::class) {
            climb("mm_bamboo_ladder_watchtower_west", WEST, BOTTOM_WEST, TOP_WEST)
            climb("mm_bamboo_ladder_top_watchtower_west", WEST.translateLevel(2), TOP_WEST, BOTTOM_WEST)
            climb("mm_bamboo_ladder_watchtower_east", EAST, BOTTOM_EAST, TOP_EAST)
            climb("mm_bamboo_ladder_top_watchtower_east", EAST.translateLevel(2), TOP_EAST, BOTTOM_EAST)
        }

    @Test
    fun GameTestState.`every landing tile is walkable on the real map`() =
        runAdvancedGameTest { advanced ->
            val real = advanced.readOnly.collision
            for (tile in listOf(BOTTOM_WEST, TOP_WEST, BOTTOM_EAST, TOP_EAST)) {
                check(walkable(real, tile)) { "watchtower tile $tile is blocked or unloaded" }
            }
        }

    @Test
    fun GameTestState.`the real map places the four ladders as the rows assume`() =
        runAdvancedGameTest { advanced ->
            val registry = advanced.readOnly.locRegistry
            for ((id, at, angle) in MAP_LOCS) {
                val found =
                    registry.findAll(ZoneKey.from(at)).any {
                        it.id == id && it.coords == at && it.shape == LocShape.CentrepieceStraight && it.angle == angle
                    }
                check(found) { "loc $id is not at $at facing $angle on the real map" }
            }
        }

    private fun GameTestScope.climb(name: String, at: CoordGrid, stand: CoordGrid, expected: CoordGrid) {
        val type = findLocTypes { it.internalName == name }.first()
        val op = if (at.level == 0) "Climb-up" else "Climb-down"
        val slot = type.op.indexOfFirst { it.equals(op, ignoreCase = true) } + 1
        check(slot in 1..3) { "$name has no '$op' op (ops=${type.op.toList()})" }
        val angle = MAP_LOCS.first { it.second == at }.third
        allocZoneCollision(at)
        val loc = placeMapLoc(at, type, LocShape.CentrepieceStraight, angle)
        allocZoneCollision(stand)
        allocZoneCollision(expected)
        player.teleport(stand)
        when (slot) {
            1 -> player.opLoc1(loc)
            2 -> player.opLoc2(loc)
            else -> player.opLoc3(loc)
        }
        var ticks = 0
        while (player.coords != expected && ticks < 6) {
            advance(ticks = 1)
            ticks++
        }
        // From the top, all the way down: level 0, not the open scaffolding on level 1.
        if (op == "Climb-down") assertEquals(0, player.coords.level, "$name '$op' at $at lands on level ${player.coords.level}")
        assertEquals(expected, player.coords, "$name '$op' at $at")
    }

    private fun walkable(map: CollisionFlagMap, c: CoordGrid): Boolean =
        map.isZoneAllocated(c.x, c.z, c.level) && map[c.x, c.z, c.level] and BLOCKING == 0

    private companion object {
        /** The ladders' tile, at the bottom (level 0); the tops stand on the same tile at level 2. */
        val WEST = CoordGrid(2713, 2766, 0)
        val EAST = CoordGrid(2729, 2766, 0)
        /** The Climb-up rows' landings, and the Climb-down rows' (beside the ladder, as up lands beside it). */
        val TOP_WEST = CoordGrid(2712, 2766, 2)
        val TOP_EAST = CoordGrid(2730, 2766, 2)
        val BOTTOM_WEST = CoordGrid(2712, 2766, 0)
        val BOTTOM_EAST = CoordGrid(2730, 2766, 0)
        /** 4775/4774 the bottoms, 4777/4776 the tops, as the cache map places them. */
        val MAP_LOCS =
            listOf(
                Triple(4775, WEST, LocAngle.East),
                Triple(4774, EAST, LocAngle.West),
                Triple(4777, WEST.translateLevel(2), LocAngle.East),
                Triple(4776, EAST.translateLevel(2), LocAngle.West),
            )
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
