package org.rsmod.content.areas.misc.warriorsguild

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.loc.LocType
import org.rsmod.map.CoordGrid

/**
 * The cyclops room's door (rsmod-backlog#1455 part B). The same two loc types are the animation
 * room's door on the ground floor: there they stay a plain door both ways. On the top floor going in
 * needs 100 tokens, and going out always works, also with none (nobody inside is locked in).
 */
@Execution(ExecutionMode.SAME_THREAD)
class CyclopsDoorTest {
    @Test
    fun GameTestState.`the ground floor door passes both ways with no tokens`() =
        doorTest(CoordGrid(6400, 7040, 0), LocAngle.South) { door ->
            // South wall: the door's tile is north of the wall line.
            val north = door.coords
            val south = door.coords.translateZ(-1)
            player.placeAt(south)
            player.opLoc1(door)
            advanceUntil({ player.coords == north }, timeoutTicks = 10) { "not through northwards" }
            player.opLoc1(door)
            advanceUntil({ player.coords == south }, timeoutTicks = 10) { "not back through southwards" }
        }

    @Test
    fun GameTestState.`the top floor door refuses fewer than 100 tokens`() =
        doorTest(CoordGrid(6464, 7040, CyclopsRoom.Room.Top.level), LocAngle.West) { door ->
            val outside = door.coords.translateX(-1)
            player.placeAt(outside)
            player.inv[0] = InvObj(WarriorsGuildObjs.tokens, 99)
            player.opLoc1(door)
            advance(ticks = 6)
            assertEquals(outside, player.coords)
            assertEquals(99, player.inv.count(objTypes[WarriorsGuildObjs.tokens]))
        }

    @Test
    fun GameTestState.`going out of the top floor room works with no tokens`() =
        doorTest(CoordGrid(6528, 7040, CyclopsRoom.Room.Top.level), LocAngle.West) { door ->
            player.placeAt(door.coords)
            player.opLoc1(door)
            advanceUntil({ player.coords == door.coords.translateX(-1) }, timeoutTicks = 10) {
                "locked in with no tokens"
            }
        }

    @Test
    fun GameTestState.`Lorelai's door stays shut to a player she has not seen a rune defender from`() =
        doorTest(CoordGrid(6592, 7040, 0), LocAngle.East, WarriorsGuildLocs.basement_door) { door ->
            // East wall: the door's own tile is the antechamber's side.
            player.placeAt(door.coords)
            player.inv[0] = InvObj(WarriorsGuildObjs.tokens, 200)
            player.opLoc1(door)
            advance(ticks = 6)
            assertEquals(door.coords, player.coords)
            assertEquals(0, player.vars[WarriorsGuildVarBits.basementAccess])
            assertEquals(200, player.inv.count(objTypes[WarriorsGuildObjs.tokens]))
        }

    @Test
    fun GameTestState.`going out of the basement room works with no tokens`() =
        doorTest(CoordGrid(6656, 7040, 0), LocAngle.East, WarriorsGuildLocs.basement_door) { door ->
            player.placeAt(door.coords.translateX(1))
            player.opLoc1(door)
            advanceUntil({ player.coords == door.coords }, timeoutTicks = 10) { "locked in with no tokens" }
        }

    /**
     * Each door on its own off-map spot, at z 7040: placed locs' collision stays in the shared map across
     * test worlds, and AnimationRoomTest's animators stand at z 6400.
     */
    private fun GameTestState.doorTest(
        spot: CoordGrid,
        angle: LocAngle,
        type: LocType = WarriorsGuildLocs.door_l,
        body: GameTestScope.(BoundLocInfo) -> Unit,
    ) =
        runGameTest(CyclopsRoom::class) {
            for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(spot.translate(dx, dz))
            val door = placeMapLoc(spot, type, LocShape.WallStraight, angle)
            player.clearInv()
            advance(ticks = 2)
            body(door)
        }
}
