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
 * The Myths' Guild basement's south cave and the Wrath altar island (Wiki "Corsair Cove Dungeon": "The southern exit
 * leads to a small island south of the Guild, and contains the Wrath Altar"): the basement's cave (31807, "Enter") had
 * no handler, nor the island's way back (31606). The rows are in `loc_transports_hand.tsv`; the locs and tiles are the
 * cache map's. Each landing is checked on the real map: the player can walk from it to the area around it (the
 * basement's ladder up; the Wrath ruins).
 */
@Execution(ExecutionMode.SAME_THREAD)
class WrathAltarCaveTest {
    @Test
    fun GameTestState.`the basement's cave leads to the island and the island's cave leads back`() =
        runGameTest(TransportFallback::class) {
            enter("ds2_ogre_corsair_dungeon_exit_to_altar", BASEMENT_CAVE, CENTRE_NORTH, BASEMENT_MOUTH, ISLAND_MOUTH)
            enter("ds2_guild_cave_entrance", ISLAND_CAVE, CENTRE_WEST, ISLAND_MOUTH, BASEMENT_MOUTH)
        }

    @Test
    fun GameTestState.`both landings are walkable and lead on, on the real map`() =
        runAdvancedGameTest { advanced ->
            val real = advanced.readOnly.collision
            for (tile in listOf(BASEMENT_MOUTH, ISLAND_MOUTH)) {
                check(walkable(real, tile)) { "Wrath altar cave tile $tile is blocked or unloaded" }
            }
            walks(real, BASEMENT_MOUTH, BASEMENT_LADDER, "the basement's ladder up")
            walks(real, ISLAND_MOUTH, WRATH_RUINS, "the Wrath ruins")
        }

    @Test
    fun GameTestState.`the real map places both caves as the rows assume`() =
        runAdvancedGameTest { advanced ->
            val registry = advanced.readOnly.locRegistry
            for ((id, at, shape) in MAP_LOCS) {
                val found =
                    registry.findAll(ZoneKey.from(at)).any {
                        it.id == id && it.coords == at && it.shape == shape.first && it.angle == shape.second
                    }
                check(found) { "loc $id is not at $at as $shape on the real map" }
            }
        }

    private fun GameTestScope.enter(
        name: String,
        at: CoordGrid,
        shape: Pair<LocShape, LocAngle>,
        stand: CoordGrid,
        expected: CoordGrid,
    ) {
        val type = findLocTypes { it.internalName == name }.first()
        val slot = type.op.indexOfFirst { it.equals("Enter", ignoreCase = true) } + 1
        check(slot == 1) { "$name has no op1 'Enter' (ops=${type.op.toList()})" }
        allocZoneCollision(at)
        val loc = placeMapLoc(at, type, shape.first, shape.second)
        allocZoneCollision(stand)
        allocZoneCollision(expected)
        player.teleport(stand)
        player.opLoc1(loc)
        var ticks = 0
        while (player.coords != expected && ticks < 6) {
            advance(ticks = 1)
            ticks++
        }
        assertEquals(expected, player.coords, "$name 'Enter' at $at")
    }

    private fun walkable(map: CollisionFlagMap, c: CoordGrid): Boolean =
        map.isZoneAllocated(c.x, c.z, c.level) && map[c.x, c.z, c.level] and BLOCKING == 0

    private fun walks(map: CollisionFlagMap, from: CoordGrid, to: CoordGrid, what: String) {
        val route =
            RouteFinding(map).findRoute(
                level = from.level,
                srcX = from.x,
                srcZ = from.z,
                destX = to.x,
                destZ = to.z,
                moveNear = false,
            )
        check(route.success && !route.alternative) { "No walk from $from to $what ($to): $route" }
    }

    private companion object {
        /** The cache map's locs (shape and angle as placed there; both 3x2). */
        val BASEMENT_CAVE = CoordGrid(1938, 8966, 1)
        val ISLAND_CAVE = CoordGrid(2444, 2819, 0)
        val CENTRE_NORTH = LocShape.CentrepieceStraight to LocAngle.North
        val CENTRE_WEST = LocShape.CentrepieceStraight to LocAngle.West
        /** ds2_ogre_corsair_dungeon_exit_to_altar, ds2_guild_cave_entrance. */
        val MAP_LOCS = listOf(Triple(31807, BASEMENT_CAVE, CENTRE_NORTH), Triple(31606, ISLAND_CAVE, CENTRE_WEST))
        /** The rows' tiles: each cave's open mouth (north of the basement cave's middle, south of the island cave's). */
        val BASEMENT_MOUTH = CoordGrid(1939, 8968, 1)
        val ISLAND_MOUTH = CoordGrid(2445, 2818, 0)
        /** Shortest Path: the basement's ladder up (32205) is climbed from 1936,9009,1. */
        val BASEMENT_LADDER = CoordGrid(1936, 9009, 1)
        /** The open tile west of the Wrath ruins (wrathtemple_ruined 34824 at 2445,2824). */
        val WRATH_RUINS = CoordGrid(2444, 2823, 0)
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
