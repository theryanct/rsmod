package org.rsmod.content.generic.locs.manholes

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid

class TrapdoorFallbackTest {
    /**
     * Ryan (b141): "Open" on the Draynor sewer trapdoor (`vampire_trap1`, 3118,3244) did nothing.
     * It must become the open trapdoor (`vampire_trap2`, Climb-down) on the same tile. Also a few
     * other unscripted trapdoors/hatches from the cache sweep (closed -> open partner).
     */
    @Test
    fun GameTestState.`unscripted trapdoors open into their open partner`() =
        runGameTest(TrapdoorFallback::class) {
            val pairs =
                listOf(
                    "vampire_trap1" to "vampire_trap2",
                    "burgh_inn_trapdoor_closed" to "burgh_inn_trapdoor_open",
                    "champions_trap_door_closed" to "champions_trap_door_open",
                    "waa_trapdoor" to "waa_trapdoor_open",
                    "elem2_stairs_door_close" to "elem2_stairs_door_open",
                )
            for ((i, pair) in pairs.withIndex()) {
                openInto(CoordGrid(0, 50, 50, 10 + i * 8, 10), pair.first, pair.second)
            }
        }

    private fun GameTestScope.openInto(tile: CoordGrid, closedName: String, openName: String) {
        val closed = findLocTypes { it.internalName == closedName }.first()
        val open = findLocTypes { it.internalName == openName }.first()
        allocZoneCollision(tile)
        val loc = placeMapLoc(tile, closed, LocShape.CentrepieceStraight, LocAngle.West)
        player.teleport(tile.translateX(-1))
        val slot = closed.op.indexOfFirst { it.equals("Open", ignoreCase = true) } + 1
        when (slot) {
            1 -> player.opLoc1(loc)
            2 -> player.opLoc2(loc)
            else -> error("$closedName has Open in slot $slot")
        }
        var ticks = 0
        while (locExists(loc) && ticks < 5) {
            advance(ticks = 1)
            ticks++
        }
        assertFalse(locExists(loc), "$closedName at $tile did not open")
        val swapped = findLocs(tile).firstOrNull { it.coords == tile && it.id == open.id }
        assertNotNull(swapped, "$openName not in place at $tile")
    }
}
