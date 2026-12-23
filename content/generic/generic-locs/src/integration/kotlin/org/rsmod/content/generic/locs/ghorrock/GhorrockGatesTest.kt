package org.rsmod.content.generic.locs.ghorrock

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.locs.doors.DoorFallback
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid

/**
 * The Ghorrock Dungeon's gates on the way to Duke Sucellus, as the cache places them (shape 0, the angle given):
 * the padlocked metal gates open (Wiki: the dungeon is open to all after Secrets of the North; no script binds them, the
 * door fallback swings them) and let the player through both ways; the medallion gate by his asylum stays shut until
 * Desert Treasure II is built (GhorrockMedallionGate), and without its binding the fallback would open it.
 */
class GhorrockGatesTest {
    @Test
    fun GameTestState.`every padlocked gate opens and lets the player through both ways`() {
        for ((at, angle, across) in PADLOCKS) {
            runGameTest(DoorFallback::class, GhorrockMedallionGate::class) {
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

    @Test
    fun GameTestState.`the medallion gate stays shut`() =
        runGameTest(DoorFallback::class, GhorrockMedallionGate::class) {
            val gate = placeMedallion()
            player.opLoc1(gate)
            // advance() clears the captured messages every tick: look on each one.
            advanceUntil({ runCatching { assertMessageSent(GhorrockMedallionGate.LOCKED) }.isSuccess }, timeoutTicks = 4) {
                "no '${GhorrockMedallionGate.LOCKED}'"
            }
            advance(ticks = 3)
            check(locExists(gate)) { "the medallion gate opened" }
            assertEquals(MEDALLION_OUT, player.coords, "the player was moved")
            player.walk(MEDALLION_IN)
            advance(ticks = 3)
            assertEquals(MEDALLION_OUT, player.coords, "walked through the shut medallion gate")
        }

    /** Must-fail of the one above: without GhorrockMedallionGate the door fallback swings the gate open. */
    @Test
    fun GameTestState.`without its binding the fallback opens the medallion gate`() =
        runGameTest(DoorFallback::class) {
            val gate = placeMedallion()
            player.opLoc1(gate)
            advanceUntil({ !locExists(gate) }, timeoutTicks = 5) { "the fallback left the medallion gate shut" }
        }

    private fun GameTestScope.placeMedallion(): BoundLocInfo {
        val type = findLocTypes { it.internalName == "dt2_ghorrock_medallion_gate" }.first()
        check(type.op[0].equals("Open", ignoreCase = true)) { "medallion gate op1 is ${type.op[0]}" }
        allocZoneCollision(MEDALLION)
        allocZoneCollision(MEDALLION_IN)
        val gate = placeMapLoc(MEDALLION, type, LocShape.WallStraight, LocAngle.East)
        player.teleport(MEDALLION_OUT)
        return gate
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
        /** The medallion gate (cache: 3023,6425, shape 0, angle 2: its east edge); the asylum's side is east. */
        val MEDALLION = CoordGrid(3023, 6425)
        val MEDALLION_OUT = CoordGrid(3024, 6425)
        val MEDALLION_IN = CoordGrid(3023, 6425)
    }
}
