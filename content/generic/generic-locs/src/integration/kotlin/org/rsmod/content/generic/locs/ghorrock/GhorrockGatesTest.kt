package org.rsmod.content.generic.locs.ghorrock

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.locs.doors.DoorFallback
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid

/**
 * The Ghorrock Dungeon's gates on the way to Duke Sucellus, as the cache places them (shape 0, the angle given):
 * the padlocked metal gates open (Wiki: the dungeon is open to all after Secrets of the North; no script binds them, the
 * door fallback swings them) and let the player through both ways.
 */
class GhorrockGatesTest {
    @Test
    fun GameTestState.`every padlocked gate opens and lets the player through both ways`() {
        for ((at, angle, across) in PADLOCKS) {
            runGameTest(DoorFallback::class) {
                val type = findLocTypes { it.internalName == "ghorrock_metal_gate_padlock_closed" }.first()
                check(type.op[0].equals("Open", ignoreCase = true)) { "padlock op1 is ${type.op[0]}" }
                val near = at
                val far = at.translate(across.first, across.second)
                allocZoneCollision(near)
                allocZoneCollision(far)
                val gate = placeMapLoc(at, type, LocShape.WallStraight, angle)
                player.teleport(near)
                player.walk(far)
                advance(ticks = 3)
                assertEquals(near, player.coords, "$at: walked through the shut padlocked gate")
                player.opLoc1(gate)
                advanceUntil({ !locExists(gate) }, timeoutTicks = 5) { "$at: the padlocked gate didn't open" }
                cross(near, far, "$at in")
                cross(far, near, "$at out")
            }
        }
    }

    private fun GameTestScope.cross(from: CoordGrid, to: CoordGrid, what: String) {
        player.teleport(from)
        player.walk(to)
        advanceUntil({ player.coords == to }, timeoutTicks = 4) { "$what: stuck at ${player.coords}, not $to" }
    }

    private companion object {
        /**
         * The padlocked gates (cache: ghorrock_metal_gate_padlock_closed, shape 0): the tile, its angle and the step
         * across its wall. Angle 3 is a wall on the south edge, angle 2 on the east edge. (Duke Sucellus's own gates, 49138,
         * are out of reach until his fight ships: the Salt Mine's cave shows no Enter.)
         */
        val PADLOCKS =
            listOf(
                Triple(CoordGrid(2916, 10338), LocAngle.South, 0 to -1),
                Triple(CoordGrid(2918, 10321), LocAngle.East, 1 to 0),
                Triple(CoordGrid(2924, 10329), LocAngle.East, 1 to 0),
            )
    }
}
