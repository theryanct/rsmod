package org.rsmod.content.generic.locs.signpost.test

import org.junit.jupiter.api.Test
import org.rsmod.api.player.events.interact.LocEvents
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.locs.signpost.SignReadScript
import org.rsmod.content.generic.locs.signpost.SignpostScript
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid

class SignReadTest {
    /**
     * Op-coverage C1 (2026-12-12): Read on these signs did nothing. The dig site signs send their
     * Wiki line ("Level 1 digs only.", Signpost (Digsite)); the West Varrock post opens the
     * compass.
     */
    @Test
    fun GameTestState.`dig site sign sends its line`() =
        runGameTest(SignReadScript::class) {
            val sign = place(CoordGrid(0, 50, 50, 10, 10), "digsign1")
            val bus = eventBus
            println("DIAG claimed op1=" + bus.isClaimed(LocEvents.Op1::class.java, sign.id) + " ap1=" + bus.isClaimed(LocEvents.Ap1::class.java, sign.id) + " id=" + sign.id + " player=" + player.coords + " loc=" + sign.coords)
            player.opLoc1(sign)
            for (t in 1..5) {
                advance(ticks = 1)
                println("DIAG t=" + t + " player=" + player.coords + " modals=" + player.ui.modals.isNotEmpty())
            }
            assertMessageSent("Level 1 digs only.")
        }

    @Test
    fun GameTestState.`west varrock signpost opens the compass`() =
        runGameTest(SignpostScript::class) {
            // The post's real tile: its enum entry is keyed by the loc's coords.
            val post = place(CoordGrid(0, 51, 52, 4, 4), "fai_varrock_signpost_1")
            player.opLoc1(post)
            var ticks = 0
            while (player.ui.modals.isEmpty() && ticks < 5) {
                advance(ticks = 1)
                ticks++
            }
            assertTrue(player.ui.modals.isNotEmpty()) { "the West Varrock post opened nothing" }
        }

    private fun GameTestScope.place(tile: CoordGrid, name: String): BoundLocInfo {
        val type = findLocTypes { it.internalName == name }.first()
        allocZoneCollision(tile)
        val loc = placeMapLoc(tile, type, LocShape.CentrepieceStraight, LocAngle.West)
        player.teleport(tile.translateX(-1))
        return loc
    }
}
