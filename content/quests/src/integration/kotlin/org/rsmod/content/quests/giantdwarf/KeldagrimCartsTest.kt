package org.rsmod.content.quests.giantdwarf

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.framework.BuiltQuests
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
            player.inv[0] = InvObj(obj("dwarf_minecart_ticket_kelda_ice"))
            val cart = cartAt(track.tile)
            player.opLoc1(cart)
            waitNear(KeldagrimCarts.ICE_ARRIVAL, cart)
            assertEquals(0, player.inv.count(obj("dwarf_minecart_ticket_kelda_ice")))
        }

    @Test
    fun GameTestState.`no ticket, no ride`() =
        runGameTest(KeldagrimCarts::class) {
            val track = KeldagrimCarts.CARTS[0]
            setUp(track.tile, started = true)
            val start = player.coords
            val cart = cartAt(track.tile)
            player.opLoc1(cart)
            val seen = advanceCollecting(8)
            assertTrue(player.coords.chebyshevDistance(start) <= 2) { "rode without a ticket: ${player.coords}; messages=$seen" }
        }

    @Test
    fun GameTestState.`the grand exchange trapdoor rides free once the giant dwarf is started`() =
        runGameTest(KeldagrimCarts::class) {
            val trapdoor = CoordGrid(3140, 3504, 0)
            setUp(trapdoor, started = true)
            val loc = placeMapLoc(trapdoor, loc("ge_keldagrim_trapdoor"))
            player.opLoc2(loc)
            waitNear(KeldagrimCarts.RAIL_TERMINUS, loc)
        }

    @Test
    fun GameTestState.`carts need the giant dwarf started`() =
        runGameTest(KeldagrimCarts::class) {
            val track = KeldagrimCarts.CARTS[1]
            setUp(track.tile, started = false)
            val start = player.coords
            val cart = cartAt(track.tile)
            player.opLoc1(cart)
            val seen = advanceCollecting(8)
            assertTrue(player.coords.chebyshevDistance(start) <= 2) { "rode before the quest: ${player.coords}; messages=$seen" }
        }

    /**
     * Quest unlock gate (Ryan 12-08: every unlock locked until its quest is done; unlock_probes.py):
     * the White Wolf Mountain cart needs Fishing Contest (the dwarves there are "our brothers").
     * Before it: no ride with a ticket. After: the ticket rides to Keldagrim.
     */
    @Test
    fun GameTestState.`the white wolf mountain cart needs fishing contest`() =
        runGameTest(KeldagrimCarts::class) {
            val track = KeldagrimCarts.CARTS[4]
            val ticket = obj("dwarf_minecart_ticket_whitewolf_kelda")
            val fishingContest = BuiltQuests.all.first { it.name == "Fishing Contest" }
            setUp(track.tile, started = true)
            player.setQuestState(fishingContest, fishingContest.complete - 1)
            player.inv[0] = InvObj(ticket)
            val start = player.coords
            val cart = cartAt(track.tile)
            player.opLoc1(cart)
            val seen = advanceCollecting(8)
            assertTrue(player.coords.chebyshevDistance(start) <= 2) { "rode before fishing contest: ${player.coords}; messages=$seen" }
            assertEquals(1, player.inv.count(ticket), "ticket used before fishing contest")

            player.setQuestState(fishingContest, fishingContest.complete)
            player.opLoc1(cart)
            waitNear(KeldagrimCarts.RAIL_TERMINUS, cart)
        }

    /** CI 48121672159: the player ended 3-5 tiles off, no ride and no trace; say what happened. */
    private fun GameTestScope.waitNear(dest: CoordGrid, loc: BoundLocInfo) {
        val seen = mutableListOf<String>()
        repeat(15) {
            advance()
            seen += client.filterIsInstance<MessageGame>().map { it.message }
            if (player.coords.chebyshevDistance(dest) <= 5) return
        }
        error("no ride: at ${player.coords}, loc ${loc.coords} (${loc.entity.id}); messages=$seen; inv=${player.inv.filterNotNull().map { it.id }}")
    }

    private fun GameTestScope.advanceCollecting(ticks: Int): List<String> {
        val seen = mutableListOf<String>()
        repeat(ticks) {
            advance()
            seen += client.filterIsInstance<MessageGame>().map { it.message }
        }
        return seen
    }

    /** The plugin places the carts at startup/login; place one here only if it didn't. */
    private fun GameTestScope.cartAt(tile: CoordGrid): BoundLocInfo {
        advance(ticks = 1)
        val cart = loc("keldagrim_train_cart")
        // findLoc matches anywhere in the zone: CI 48132389880 opened track 1 (GE) for track 0.
        val placed = findLocs(tile).firstOrNull { it.id == cart.id && it.coords == tile } ?: return placeMapLoc(tile, cart)
        return BoundLocInfo(placed, cart)
    }

    private fun GameTestScope.obj(name: String) = firstObjType { it.internalName == name }

    private fun GameTestScope.loc(name: String) = findLocTypes { it.internalName == name }.first()

    private fun GameTestScope.setUp(near: CoordGrid, started: Boolean) {
        for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(near.translate(dx, dz))
        for (dest in listOf(KeldagrimCarts.ICE_ARRIVAL, KeldagrimCarts.RAIL_TERMINUS, KeldagrimCarts.GE_ARRIVAL)) {
            allocZoneCollision(dest)
        }
        player.teleport(near.translate(1, 0))
        player.clearInv()
        // Main's GIANT_DWARF / GdStages are internal (not visible to this source set): by name.
        player.setQuestState(BuiltQuests.all.first { it.name == "The Giant Dwarf" }, if (started) STARTED else 0)
    }

    private companion object {
        /** GdStages.STARTED (internal to main). */
        const val STARTED = 10
    }
}
