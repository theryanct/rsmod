package org.rsmod.content.generic.locs.doors

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.locs.doors.DoorFallback
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.map.CoordGrid

class DoorFallbackTest {
    /**
     * Regression (2026-11-29): the fallback door swing ended with delay(1), so the player stood
     * frozen for a tick after opening any unscripted door. They must move the tick after it opens.
     */
    @Test
    fun GameTestState.`player moves the tick after a fallback door opens`() =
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

            // The tick after the door opens the player must already step through it.
            val start = player.coords
            player.walk(start.translateX(-1))
            advance(ticks = 1)
            assertNotEquals(start, player.coords, "player did not move the tick after opening")
        }

    /**
     * Ryan (2026-11-29): the south railing gate by Lawgof's camp (Dwarf Cannon) is a double gate of
     * `mcannon_dwarf_railing_gate` + `mcannon_dwarf_railing_gate_mir` on the south edges of
     * (2567,3456) and (2568,3456). The left leaf swung about its west hinge, but the right leaf
     * swung about the gate's centre. Each leaf must pivot on its own outer edge: left -> west edge
     * of (x, z-1), right -> east edge of (x+1, z-1); closing puts both back. Covers both click
     * orders (partner still closed / partner already open).
     */
    @Test
    fun GameTestState.`double gate leaves swing about their own hinges`() =
        runGameTest(DoorFallback::class) {
            val leftType = findLocTypes { it.internalName == "mcannon_dwarf_railing_gate" }.first()
            val rightType =
                findLocTypes { it.internalName == "mcannon_dwarf_railing_gate_mir" }.first()
            // Open Varrock street tiles (no map locs nearby to block the walk or the swing).
            val base = CoordGrid(0, 50, 53, 24, 35)
            val left = placeMapLoc(base, leftType, LocShape.WallStraight, LocAngle.South)
            val right =
                placeMapLoc(base.translateX(1), rightType, LocShape.WallStraight, LocAngle.South)

            // Right leaf first: its partner is still closed beside it.
            val rightOpen = swingLeaf(right, rightType, base.translate(1, -1), LocAngle.East)
            val leftOpen = swingLeaf(left, leftType, base.translateZ(-1), LocAngle.West)

            // Close both: each goes back onto its own tile and the south edge.
            val rightShut = swingLeaf(rightOpen, rightType, base.translateX(1), LocAngle.South)
            val leftShut = swingLeaf(leftOpen, leftType, base, LocAngle.South)

            // Left leaf first this time: the right leaf's partner is already swung open.
            swingLeaf(leftShut, leftType, base.translateZ(-1), LocAngle.West)
            swingLeaf(rightShut, rightType, base.translate(1, -1), LocAngle.East)
        }

    /**
     * Ryan (2026-11-29): "Open" on a desert curtain (`desertdoorclosed`, Al Kharid / Shantay Pass /
     * Pollnivneach) swung it like a door. Curtains swap to their partner IN PLACE: Open -> the open
     * variant on the SAME tile with the SAME angle and shape; Close -> back. Also covers the
     * Kourend tent doors, whose `_l` leaf pairs by "_open" after "door"
     * (`mdaughter_tent_door_openl` <-> `mdaughter_tent_doorl`).
     */
    @Test
    fun GameTestState.`curtains swap in place without turning`() =
        runGameTest(DoorFallback::class) {
            val closed = findLocTypes { it.internalName == "desertdoorclosed" }.first()
            val open = findLocTypes { it.internalName == "desertdooropen" }.first()
            val base = CoordGrid(0, 50, 53, 24, 35)
            val curtain = placeMapLoc(base, closed, LocShape.WallStraight, LocAngle.South)
            val opened = swapCurtain(curtain, closed, open)
            swapCurtain(opened, open, closed)

            val tentOpen = findLocTypes { it.internalName == "mdaughter_tent_door_openl" }.first()
            val tentShut = findLocTypes { it.internalName == "mdaughter_tent_doorl" }.first()
            val tile = base.translateX(4)
            val tent = placeMapLoc(tile, tentOpen, LocShape.WallStraight, LocAngle.East)
            val shut = swapCurtain(tent, tentOpen, tentShut)
            swapCurtain(shut, tentShut, tentOpen)
        }

    /**
     * The Wizards' Tower staircase room's only door is diagonal: it fills its whole tile, so the
     * player gets through only if opening it frees that tile. Going in (from the north, and from the
     * east, where the open leaf lands) and coming out (from the south and the west).
     */
    @Test
    fun GameTestState.`a diagonal door opens and lets the player through`() {
        // The tower's door is angle 1: north and east are outside, south and west are inside.
        val sides =
            listOf(
                Triple("north", 0, 1),
                Triple("east", 1, 0),
                Triple("south", 0, -1),
                Triple("west", -1, 0),
            )
        for ((name, dx, dz) in sides) {
            runGameTest(DoorFallback::class) {
                val type = findLocTypes { it.internalName == "fai_wiztower_poor_door" }.first()
                val open = findLocTypes { it.internalName == "fai_wiztower_poor_door_open" }.first()
                val tile = CoordGrid(0, 50, 53, 24, 35)
                val door = placeMapLoc(tile, type, LocShape.WallDiagonal, LocAngle.North)
                player.teleport(tile.translate(dx, dz))

                player.walk(tile)
                advance(ticks = 3)
                assertNotEquals(tile, player.coords, "walked onto the shut door from the $name")

                player.teleport(tile.translate(dx, dz))
                player.opLoc1(door)
                var ticks = 0
                while (locExists(door) && ticks < 5) {
                    advance(ticks = 1)
                    ticks++
                }
                assertFalse(locExists(door), "the diagonal door did not open from the $name")
                assertTrue(locExists(tile.translateX(1), open), "the open leaf is not beside the doorway")

                player.walk(tile)
                advance(ticks = 2)
                assertEquals(tile, player.coords, "could not step into the doorway from the $name")
                val farSide = if (name == "north" || name == "east") -1 else 1
                player.walk(tile.translateZ(farSide))
                advance(ticks = 2)
                assertEquals(tile.translateZ(farSide), player.coords, "could not leave from the $name")
            }
        }
    }

    /** Clicks [curtain] and asserts it became [into] on the same tile, angle and shape. */
    private fun GameTestScope.swapCurtain(
        curtain: BoundLocInfo,
        from: UnpackedLocType,
        into: UnpackedLocType,
    ): BoundLocInfo {
        player.teleport(curtain.coords)
        player.opLoc1(curtain)
        var ticks = 0
        while (locExists(curtain) && ticks < 5) {
            advance(ticks = 1)
            ticks++
        }
        assertFalse(locExists(curtain), "${from.internalName} at ${curtain.coords} did not swap")
        val swapped =
            findLocs(curtain.coords).firstOrNull { it.coords == curtain.coords && it.id == into.id }
        assertNotNull(swapped, "${into.internalName} not in place at ${curtain.coords}")
        assertEquals(curtain.angle, swapped!!.angle, "${into.internalName} turned")
        assertEquals(curtain.shape, swapped.shape, "${into.internalName} changed shape")
        return BoundLocInfo(swapped, into)
    }

    /** Clicks [leaf], waits for it to swing and asserts the new leaf's coords and angle. */
    private fun GameTestScope.swingLeaf(
        leaf: BoundLocInfo,
        type: UnpackedLocType,
        expectCoords: CoordGrid,
        expectAngle: LocAngle,
    ): BoundLocInfo {
        player.teleport(leaf.coords)
        player.opLoc1(leaf)
        var ticks = 0
        while (locExists(leaf) && ticks < 5) {
            advance(ticks = 1)
            ticks++
        }
        assertFalse(locExists(leaf), "${type.internalName} at ${leaf.coords} did not swing")
        assertTrue(locExists(expectCoords, type), "${type.internalName} not at $expectCoords")
        val moved = findLocs(expectCoords).firstOrNull { it.coords == expectCoords && it.id == type.id }
        assertNotNull(moved, "${type.internalName} not at $expectCoords after swinging")
        assertEquals(expectCoords, moved!!.coords)
        assertEquals(expectAngle, moved.angle, "${type.internalName} angle at $expectCoords")
        return BoundLocInfo(moved, type)
    }
}
