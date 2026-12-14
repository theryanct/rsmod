package org.rsmod.content.generic.locs.transports

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.locs.transports.TransportFallback
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid

/**
 * Trapdoors whose "Open" is the move itself (no open form in the cache): Shortest Path's "Open
 * Trapdoor" rows in `loc_transports.tsv` serve them. The Canifis trapdoor (5055, 3495,3464) leads to
 * 3477,9845. A multiloc's form is not one: the Grand Tree's 2446 "Open" (a form of 2444) stays
 * unmoved, since the Wiki gates that trapdoor on The Grand Tree.
 */
@Execution(ExecutionMode.SAME_THREAD)
class OpenTrapdoorMoveTest {
    @Test
    fun GameTestState.`the canifis trapdoor opens into the cave below`() =
        runGameTest(TransportFallback::class) {
            assertEquals(CANIFIS_DEST, open(CANIFIS_TRAPDOOR, CANIFIS_AT, CANIFIS_STAND))
        }

    @Test
    fun GameTestState.`a multiloc form's open is not a move`() =
        runGameTest(TransportFallback::class) {
            assertEquals(GRAND_TREE_STAND, open(GRAND_TREE_FORM, GRAND_TREE_AT, GRAND_TREE_STAND))
        }

    /** Opens loc [id] at [at] from [stand] and returns where the player is a few ticks later. */
    private fun GameTestScope.open(id: Int, at: CoordGrid, stand: CoordGrid): CoordGrid {
        val type = findLocTypes { it.id == id }.first()
        check(type.op.getOrNull(0).equals("Open", ignoreCase = true)) { "loc $id op1 is not Open (${type.op.toList()})" }
        allocZoneCollision(at)
        val loc = placeMapLoc(at, type, LocShape.CentrepieceStraight, LocAngle.West)
        allocZoneCollision(stand)
        player.teleport(stand)
        player.opLoc1(loc)
        advance(ticks = 6)
        return player.coords
    }

    private companion object {
        /** Shortest Path transports.tsv: "3495 3464 0 / 3477 9845 0 / Open Trapdoor 5055". */
        const val CANIFIS_TRAPDOOR = 5055
        val CANIFIS_AT = CoordGrid(3495, 3464, 0)
        val CANIFIS_STAND = CoordGrid(3495, 3465, 0)
        val CANIFIS_DEST = CoordGrid(3477, 9845, 0)

        /** Shortest Path transports.tsv: "2464 3497 0 / 2464 9897 0 / Open Trapdoor 2446". */
        const val GRAND_TREE_FORM = 2446
        val GRAND_TREE_AT = CoordGrid(2464, 3497, 0)
        val GRAND_TREE_STAND = CoordGrid(2464, 3498, 0)
    }
}
