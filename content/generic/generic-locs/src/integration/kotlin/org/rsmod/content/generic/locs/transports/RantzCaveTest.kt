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
 * Rantz's cave (Wiki "Rantz's cave"; Big Chompy Bird Hunting's bellows chest is inside): its
 * entrance and both exits had no script and no transport row, so a player could not get in. The
 * rows are in `loc_transports_hand.tsv`; the locs and tiles are the cache map's.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RantzCaveTest {
    @Test
    fun GameTestState.`the entrance leads in and both exits lead out`() =
        runGameTest(TransportFallback::class) {
            enter("rantzogrecaveentrance", "Enter", ENTRANCE, CENTRE, OUTSIDE, INSIDE)
            enter("rantzogrecaveexitr", "Walk through", EXIT_R, WALL, INSIDE, OUTSIDE)
            enter("rantzogrecaveexitl", "Walk through", EXIT_L, WALL, INSIDE_L, OUTSIDE)
        }

    @Test
    fun GameTestState.`every landing and start tile is walkable on the real map`() =
        runAdvancedGameTest { advanced ->
            val real = advanced.readOnly.collision
            for (tile in listOf(OUTSIDE, INSIDE, INSIDE_L)) {
                check(walkable(real, tile)) { "Rantz's cave tile $tile is blocked or unloaded" }
            }
        }

    @Test
    fun GameTestState.`the real map places the three locs as the rows assume`() =
        runAdvancedGameTest { advanced ->
            val registry = advanced.readOnly.locRegistry
            for ((id, at, shape) in MAP_LOCS) {
                val found =
                    registry.findAll(ZoneKey.from(at)).any {
                        it.id == id &&
                            it.coords == at &&
                            it.shape == shape.first &&
                            it.angle == shape.second
                    }
                check(found) { "loc $id is not at $at as $shape on the real map" }
            }
        }

    private fun GameTestScope.enter(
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
        assertEquals(expected, player.coords, "$name '$op' at $at")
    }

    private fun walkable(map: CollisionFlagMap, c: CoordGrid): Boolean =
        map.isZoneAllocated(c.x, c.z, c.level) && map[c.x, c.z, c.level] and BLOCKING == 0

    private companion object {
        /** The cache map's locs (shape and angle as placed there). */
        val ENTRANCE = CoordGrid(2629, 2998, 0)
        val EXIT_R = CoordGrid(2646, 9377, 0)
        val EXIT_L = CoordGrid(2647, 9377, 0)
        val CENTRE = LocShape.CentrepieceStraight to LocAngle.West
        val WALL = LocShape.WallStraight to LocAngle.North
        /** rantzogrecaveentrance, rantzogrecaveexitr, rantzogrecaveexitl. */
        val MAP_LOCS =
            listOf(
                Triple(3379, ENTRANCE, CENTRE),
                Triple(3380, EXIT_R, WALL),
                Triple(3381, EXIT_L, WALL),
            )
        /** The rows' tiles: before the entrance (Rantz's side), the exits' open neighbours. */
        val OUTSIDE = CoordGrid(2630, 2997, 0)
        val INSIDE = CoordGrid(2646, 9378, 0)
        val INSIDE_L = CoordGrid(2647, 9378, 0)
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
