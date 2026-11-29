package org.rsmod.content.generic.locs.doors

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid

class DoorFallbackTest {
    /**
     * Regression (2026-11-29): the fallback door swing ended with delay(1), so the player stood
     * frozen for a tick after opening any unscripted door. They must be free the tick it opens.
     */
    @Test
    fun GameTestState.`player is not delayed the tick a fallback door opens`() =
        runGameTest(DoorFallback::class) {
            val type = findLocTypes { it.internalName == "poordoor" }.first()
            val door =
                placeMapLoc(CoordGrid(0, 50, 50, 34, 31), type, LocShape.WallStraight, LocAngle.West)
            player.teleport(door.coords)
            player.opLoc1(door)

            var ticks = 0
            while (locExists(door) && ticks < 5) {
                advance(ticks = 1)
                ticks++
            }
            assertFalse(locExists(door), "fallback door did not open within 5 ticks")
            assertTrue(player.isNotDelayed, "player still delayed on the tick the door opened")
        }
}
