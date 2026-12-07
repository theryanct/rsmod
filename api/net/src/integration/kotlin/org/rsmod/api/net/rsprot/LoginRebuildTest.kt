package org.rsmod.api.net.rsprot

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.game.process.player.PlayerBuildAreaProcessor
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid

/**
 * Ryan 2026-12-07: logged out in the Chaos Fanatic arena at 2983,3840; the arena's login handler
 * moved him to its safe-logout spot 2979,3830 after RebuildLogin was queued for 2983,3840. Without
 * a rebuild the client's origin stays 2 zones north of the server's, so his loot at 2981,3846 drew
 * at 2981,3862 and Take found nothing there. [RspCycle] now sends a rebuild when they differ.
 */
class LoginRebuildTest {
    @Test
    fun `a login move off the RebuildLogin area needs a rebuild`() {
        val client = LoginRebuild.clientBuildArea(LOGGED_OUT.x shr 3, LOGGED_OUT.z shr 3)
        val moved = serverBuildArea(SAFE_SPOT)
        assertTrue(LoginRebuild.needsRebuild(client, moved)) { "client=$client server=$moved" }

        // What the client drew without it: zone header delta from the server's area, applied to
        // the client's own origin.
        val zoneBase = CoordGrid(LOOT.x and 7.inv(), LOOT.z and 7.inv())
        val drawnZ = client.z + (zoneBase.z - moved.z) + (LOOT.z and 7)
        assertEquals(LOOT.z + 16, drawnZ)
    }

    @Test
    fun `a login that stays put needs no extra rebuild`() {
        val client = LoginRebuild.clientBuildArea(LOGGED_OUT.x shr 3, LOGGED_OUT.z shr 3)
        assertFalse(LoginRebuild.needsRebuild(client, serverBuildArea(LOGGED_OUT)))
        assertFalse(LoginRebuild.needsRebuild(null, serverBuildArea(SAFE_SPOT)))
    }

    /** The server's build area for a player standing at [coords] (PlayerBuildAreaProcessor). */
    private fun serverBuildArea(coords: CoordGrid): CoordGrid {
        val player = Player()
        player.coords = coords
        PlayerBuildAreaProcessor().process(player)
        return player.buildArea
    }

    private companion object {
        val LOGGED_OUT = CoordGrid(2983, 3840, 0)
        val SAFE_SPOT = CoordGrid(2979, 3830, 0)
        val LOOT = CoordGrid(2981, 3846, 0)
    }
}
