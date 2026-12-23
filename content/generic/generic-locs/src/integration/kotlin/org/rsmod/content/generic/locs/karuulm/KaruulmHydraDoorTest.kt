package org.rsmod.content.generic.locs.karuulm

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.locs.doors.DoorFallback
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid

/**
 * The Alchemical Hydra's door stays shut while his chamber is empty: both halves, Open and Quick-open. Without
 * [KaruulmHydraDoor] the generic door fallback swings each half open (checked first, so the refusal is what keeps
 * it shut).
 */
class KaruulmHydraDoorTest {
    @Test
    fun GameTestState.`without the refusal the door fallback would open it`() =
        runGameTest(DoorFallback::class) {
            for ((i, name) in HALVES.withIndex()) {
                val door = placeDoor(name, TILE.translateX(3 * i))
                player.teleport(door.coords)
                player.opLoc1(door)
                advance(ticks = 5)
                check(!locExists(door)) { "$name: the fallback left it shut, so the refusal test proves nothing" }
            }
        }

    @Test
    fun GameTestState.`both halves stay shut on Open and Quick-open`() =
        runGameTest(DoorFallback::class, KaruulmHydraDoor::class) {
            var spot = 0
            for (name in HALVES) {
                for (op in 1..2) {
                    val door = placeDoor(name, TILE.translateX(3 * spot++))
                    player.teleport(door.coords)
                    if (op == 1) player.opLoc1(door) else player.opLoc2(door)
                    advance(ticks = 5)
                    check(locExists(door)) { "$name op$op: the door opened" }
                }
            }
        }

    private fun GameTestScope.placeDoor(name: String, at: CoordGrid = TILE): BoundLocInfo {
        val type = findLocTypes { it.internalName == name }.first()
        return placeMapLoc(at, type, LocShape.WallStraight, LocAngle.East)
    }

    private companion object {
        val HALVES = listOf("karuulm_hydra_room_door", "karuulm_hydra_room_door_m")

        /** Open Varrock street tiles (as DoorFallbackTest): no map locs in the way. */
        val TILE = CoordGrid(0, 50, 53, 24, 35)
    }
}
