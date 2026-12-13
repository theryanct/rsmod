package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.registry.region.RegionRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.belowicemountain.BelowIceMountain
import org.rsmod.content.quests.belowicemountain.BelowIceMountain.Companion.BELOW_ICE_MOUNTAIN
import org.rsmod.content.quests.belowicemountain.BelowIceMountain.Companion.DOOR
import org.rsmod.content.quests.belowicemountain.BelowIceMountain.Companion.INSIDE
import org.rsmod.content.quests.belowicemountain.BelowIceMountain.Companion.OUTSIDE
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.NpcList
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocEntity
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.loc.LocShape
import org.rsmod.game.map.collision.addLoc
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.loc.LocLayerConstants

/**
 * The reviewer's bypass: the cache map holds Camdozaal post-quest (the Big Door's open pair at
 * 2951,5780 / 2954,5780, no multivar), so a stage-30 player put on the live map walked past the
 * guardian to the barronite rocks. The Wiki keeps the doors shut until Willow's bag is looted
 * (Transcript: "A sound of doors opening occurs"), so from 30 until complete the room is an
 * instance with `bim_ruins_door_closed` on the doorway; complete players enter the live map.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BelowIceMountainRuinsTest {
    class Deps @Inject constructor(val npcs: NpcList)

    @Test
    fun GameTestState.`on the real map the closed big door cuts the room off from the rocks`() =
        runAdvancedGameTest { advanced ->
            val real = advanced.readOnly.collision
            check(real.isZoneAllocated(INSIDE.x, INSIDE.z, INSIDE.level)) {
                "no real collision at $INSIDE"
            }
            // The route search window around INSIDE, copied as is (unallocated stays unallocated).
            val copy = CollisionFlagMap()
            for (x in INSIDE.x - SEARCH..INSIDE.x + SEARCH) {
                for (z in INSIDE.z - SEARCH..INSIDE.z + SEARCH) {
                    if (real.isZoneAllocated(x, z, 0)) copy[x, z, 0] = real[x, z, 0]
                }
            }
            assertTrue(reachesRocks(copy)) { "the live map's open doors should lead to the rocks" }
            val closed = cacheTypes.locs.types.values.first { it.internalName == CLOSED_DOOR }
            val shape = LocShape.CentrepieceStraight.id
            val entity = LocEntity(closed.id, shape, LocAngle.West.id)
            copy.addLoc(LocInfo(LocLayerConstants.of(shape), DOOR, entity), closed)
            assertFalse(reachesRocks(copy)) {
                "INSIDE still reaches the rocks past the closed door"
            }
        }

    @Test
    fun GameTestState.`a stage 30 player enters a sealed instance with the guardian`() =
        runInjectedGameTest(Deps::class, null, BelowIceMountain::class) { deps ->
            val door = setUpEntrance()
            player.setQuestState(BELOW_ICE_MOUNTAIN, BelowIceMountain.RUINS_OPEN)
            val offset = enter(door)
            assertSealed(offset)
            advance(ticks = 2)
            val guardian = deps.npcs.firstOrNull { it.type.internalName == GUARDIAN }
            assertNotNull(guardian) { "no guardian woke" }
            assertTrue(RegionRegistry.inWorkingArea(guardian!!.coords)) {
                "guardian on the live map: ${guardian.coords}"
            }
        }

    @Test
    fun GameTestState.`a stage 40 player is still behind the closed door`() =
        runInjectedGameTest(Deps::class, null, BelowIceMountain::class) { deps ->
            val door = setUpEntrance()
            player.setQuestState(BELOW_ICE_MOUNTAIN, BelowIceMountain.GUARDIAN_DEAD)
            val offset = enter(door)
            assertSealed(offset)
            advance(ticks = 2)
            assertNull(deps.npcs.firstOrNull { it.type.internalName == GUARDIAN }) {
                "a second guardian woke"
            }
        }

    @Test
    fun GameTestState.`a player who completed the quest enters the live ruins`() =
        runInjectedGameTest(Deps::class, null, BelowIceMountain::class) { _ ->
            val door = setUpEntrance()
            player.setQuestState(BELOW_ICE_MOUNTAIN, BelowIceMountain.COMPLETE)
            player.opLoc1(door)
            advanceUntil({ player.coords == INSIDE }, timeoutTicks = 10) {
                "not let in: ${player.coords}"
            }
        }

    @Test
    fun GameTestState
        .`logging out of the room, or in on the live ruins at stage 30, goes outside`() =
        runInjectedGameTest(Deps::class, null, BelowIceMountain::class) { _ ->
            val door = setUpEntrance()
            player.setQuestState(BELOW_ICE_MOUNTAIN, BelowIceMountain.RUINS_OPEN)
            enter(door)
            relog()
            advance(ticks = 2)
            assertTrue(player.coords == OUTSIDE) { "after a logout in the room: ${player.coords}" }

            allocZoneCollision(INSIDE)
            player.teleport(INSIDE)
            relog()
            advance(ticks = 2)
            assertTrue(player.coords == OUTSIDE) {
                "after a stage-30 login on the live map: ${player.coords}"
            }
        }

    /** The live map's open doors, and the entrance's `bim_door` (shown from bim 30) to op. */
    private fun GameTestScope.setUpEntrance(): BoundLocInfo {
        allocZoneCollision(DOOR)
        placeMapLoc(DOOR, locType(OPEN_LEFT))
        placeMapLoc(OPEN_RIGHT_AT, locType(OPEN_RIGHT))
        allocZoneCollision(OUTSIDE)
        allocZoneCollision(ENTRANCE)
        val door = placeMapLoc(ENTRANCE, locType("bim_door"), angle = LocAngle.North)
        player.teleport(OUTSIDE)
        advance()
        return door
    }

    /** Ops the entrance; returns the instance offset (player tile minus INSIDE). */
    private fun GameTestScope.enter(door: BoundLocInfo): Pair<Int, Int> {
        player.opLoc1(door)
        advanceUntil({ RegionRegistry.inWorkingArea(player.coords) }, timeoutTicks = 10) {
            "not moved into the room instance: ${player.coords}"
        }
        return (player.coords.x - INSIDE.x) to (player.coords.z - INSIDE.z)
    }

    private fun GameTestScope.assertSealed(offset: Pair<Int, Int>) {
        val door = DOOR.translate(offset.first, offset.second)
        assertNotNull(findLoc(door, locType(CLOSED_DOOR))) {
            "no closed door at $door: ${findLocs(door).toList()}"
        }
        assertNull(findLoc(door, locType(OPEN_LEFT))) { "the open door is still at $door" }
        val right = OPEN_RIGHT_AT.translate(offset.first, offset.second)
        assertNull(findLoc(right, locType(OPEN_RIGHT))) { "the open door is still at $right" }
    }

    private fun GameTestScope.locType(name: String): UnpackedLocType =
        findLocTypes { it.internalName == name }.first()

    /** Any barronite rock (cache map: camdozaalrock1/2, wall-shaped) reached from INSIDE. */
    private fun reachesRocks(flags: CollisionFlagMap): Boolean {
        val routes = RouteFinding(flags)
        return ROCKS.any { (rock, angle) ->
            val route =
                routes.findRoute(
                    level = INSIDE.level,
                    srcX = INSIDE.x,
                    srcZ = INSIDE.z,
                    destX = rock.x,
                    destZ = rock.z,
                    locAngle = angle,
                    locShape = LocShape.WallStraight.id,
                    moveNear = false,
                    maxWaypoints = 200,
                )
            route.success && !route.alternative
        }
    }

    private companion object {
        const val GUARDIAN = "bim_golem_boss"
        const val CLOSED_DOOR = "bim_ruins_door_closed"
        const val OPEN_LEFT = "bim_ruins_door_open_left"
        const val OPEN_RIGHT = "bim_ruins_door_open_right"
        const val SEARCH = 64

        val OPEN_RIGHT_AT = CoordGrid(2954, 5780, 0)
        /** Cache map: bim_entrance (the multiloc the door is shown by), angle 1. */
        val ENTRANCE = CoordGrid(2999, 3493, 0)

        /** Cache map: the barronite rocks nearest the ruins (shape 0, angle). */
        val ROCKS =
            listOf(
                CoordGrid(2937, 5806, 0) to 1,
                CoordGrid(2936, 5806, 0) to 1,
                CoordGrid(2941, 5810, 0) to 0,
                CoordGrid(2941, 5809, 0) to 0,
            )
    }
}
