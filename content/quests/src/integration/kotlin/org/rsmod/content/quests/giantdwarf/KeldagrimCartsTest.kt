package org.rsmod.content.quests.giantdwarf

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.map.CoordGrid

/** Wiki "Keldagrim minecart system": a ticket rides its track's cart; the GE route is free. */
class KeldagrimCartsTest {
    @Test
    fun GameTestState.`an ice mountain ticket rides track 1 and is used up`() =
        runGameTest(KeldagrimCarts::class) {
            val track = KeldagrimCarts.CARTS[0]
            setUp(track.tile, started = true)
            player.inv[0] = InvObj(CartObjs.kelda_ice)
            val cart = cartAt(track.tile)
            player.opLoc1(cart)
            advanceUntil({ player.coords.chebyshevDistance(KeldagrimCarts.ICE_ARRIVAL) <= 5 }, timeoutTicks = 15) {
                "still at ${player.coords}"
            }
            assertEquals(0, player.inv.count(CartObjs.kelda_ice))
        }

    @Test
    fun GameTestState.`no ticket, no ride`() =
        runGameTest(KeldagrimCarts::class) {
            val track = KeldagrimCarts.CARTS[0]
            setUp(track.tile, started = true)
            val start = player.coords
            val cart = cartAt(track.tile)
            player.opLoc1(cart)
            advance(ticks = 8)
            assertTrue(player.coords.chebyshevDistance(start) <= 2) { "rode without a ticket: ${player.coords}" }
        }

    @Test
    fun GameTestState.`the grand exchange trapdoor rides free once the giant dwarf is started`() =
        runGameTest(KeldagrimCarts::class) {
            val trapdoor = CoordGrid(3140, 3504, 0)
            setUp(trapdoor, started = true)
            val loc = placeMapLoc(trapdoor, CartLocs.ge_trapdoor)
            player.opLoc2(loc)
            advanceUntil({ player.coords.chebyshevDistance(KeldagrimCarts.KELDAGRIM_ARRIVAL) <= 5 }, timeoutTicks = 15) {
                "still at ${player.coords}"
            }
        }

    @Test
    fun GameTestState.`carts need the giant dwarf started`() =
        runGameTest(KeldagrimCarts::class) {
            val track = KeldagrimCarts.CARTS[1]
            setUp(track.tile, started = false)
            val start = player.coords
            val cart = cartAt(track.tile)
            player.opLoc1(cart)
            advance(ticks = 8)
            assertTrue(player.coords.chebyshevDistance(start) <= 2) { "rode before the quest: ${player.coords}" }
        }

    /** The plugin places the carts at startup/login; place one here only if it didn't. */
    private fun GameTestScope.cartAt(tile: CoordGrid): BoundLocInfo {
        advance(ticks = 1)
        val placed = findLoc(tile, CartLocs.cart) ?: return placeMapLoc(tile, CartLocs.cart)
        return BoundLocInfo(placed, locTypes[CartLocs.cart])
    }

    private fun GameTestScope.setUp(near: CoordGrid, started: Boolean) {
        for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(near.translate(dx, dz))
        for (dest in listOf(KeldagrimCarts.ICE_ARRIVAL, KeldagrimCarts.KELDAGRIM_ARRIVAL, KeldagrimCarts.GE_ARRIVAL)) {
            allocZoneCollision(dest)
        }
        player.teleport(near.translate(1, 0))
        player.clearInv()
        player.setQuestState(GIANT_DWARF, if (started) GdStages.STARTED else 0)
    }
}
