package org.rsmod.content.quests.shops

import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.shops.ShopScript
import org.rsmod.api.shops.config.ShopComponents
import org.rsmod.api.shops.config.ShopInterfaces
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.shops.GenericShopsScript
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid

/**
 * TzHaar-Hur-Tel's Equipment Store (Wiki): Trade opens the shop, paid in Tokkul (currency.sym
 * tzhaar_token) at the Wiki price: a Toktz-xil-ul (value 250) costs 375 Tokkul (sell x1.5).
 */
@Execution(ExecutionMode.SAME_THREAD)
class TzhaarTokkulShopTest {
    @Test
    fun GameTestState.`tokkul buys a toktz-xil-ul from hur-tel`() =
        runGameTest(GenericShopsScript::class, ShopScript::class) {
            val tokkul = obj("tzhaar_token")
            val ring = obj("tzhaar_throwingring")
            val hurTel = npcTypes.values.first { it.internalName == "tzhaar_merchant_equipment" }
            allocZoneCollision(TILE)
            player.teleport(TILE)
            player.inv[0] = InvObj(tokkul, 400)
            advance(ticks = 1)
            val npc = spawnNpc(TILE.translate(1, 0), hurTel)
            player.opNpc3(npc)
            advance(ticks = 3)
            Assertions.assertTrue(player.ui.containsModal(ShopInterfaces.shop_main)) {
                "Trade opened the shop interface"
            }
            val shop = checkNotNull(player.openedShop) { "no shop open" }
            val slot = shop.inv.indexOfFirst { it?.id == ring.id }
            check(slot != -1) { "no toktz-xil-ul in stock: ${shop.inv}" }
            player.ifButton(
                ShopComponents.shop_inv,
                comsub = slot + 1,
                obj = ring.id,
                op = IfButtonOp.Op2,
            )
            advance(ticks = 1)
            Assertions.assertEquals(1, player.inv.count(ring), "rings bought")
            Assertions.assertEquals(25, player.inv.count(tokkul), "tokkul left (400 - 375)")
        }

    /** Wiki "Karamja gloves" tab: worn gloves (any tier) drop the price to x1.3: 325 Tokkul. */
    @Test
    fun GameTestState.`karamja gloves cut hur-tel's toktz-xil-ul to 325 tokkul`() =
        runGameTest(GenericShopsScript::class, ShopScript::class) {
            val tokkul = obj("tzhaar_token")
            val ring = obj("tzhaar_throwingring")
            val hurTel = npcTypes.values.first { it.internalName == "tzhaar_merchant_equipment" }
            allocZoneCollision(TILE)
            player.teleport(TILE)
            player.inv[0] = InvObj(tokkul, 400)
            player.worn[Wearpos.Hands.slot] = InvObj(obj("atjun_gloves_easy"))
            advance(ticks = 1)
            val npc = spawnNpc(TILE.translate(1, 0), hurTel)
            player.opNpc3(npc)
            advance(ticks = 3)
            val shop = checkNotNull(player.openedShop) { "no shop open" }
            val slot = shop.inv.indexOfFirst { it?.id == ring.id }
            check(slot != -1) { "no toktz-xil-ul in stock: ${shop.inv}" }
            player.ifButton(
                ShopComponents.shop_inv,
                comsub = slot + 1,
                obj = ring.id,
                op = IfButtonOp.Op2,
            )
            advance(ticks = 1)
            Assertions.assertEquals(1, player.inv.count(ring), "rings bought")
            Assertions.assertEquals(75, player.inv.count(tokkul), "tokkul left (400 - 325)")
        }

    /**
     * A fixed Wiki price (stock column 5, ShopPrices): Belona's gem bag is 20 minerals, value 40.
     */
    @Test
    fun GameTestState.`belona sells a bag full of gems at the wiki price`() =
        runGameTest(GenericShopsScript::class, ShopScript::class) {
            val minerals = obj("mguild_minerals")
            val bag = obj("reward_gem_bag")
            val belona = npcTypes.values.first { it.internalName == "mguild_rewardseller" }
            allocZoneCollision(TILE)
            player.teleport(TILE)
            player.inv[0] = InvObj(minerals, 30)
            advance(ticks = 1)
            val npc = spawnNpc(TILE.translate(1, 0), belona)
            player.opNpc3(npc)
            advance(ticks = 3)
            val shop = checkNotNull(player.openedShop) { "no shop open" }
            val slot = shop.inv.indexOfFirst { it?.id == bag.id }
            check(slot != -1) { "no gem bag in stock: ${shop.inv}" }
            player.ifButton(
                ShopComponents.shop_inv,
                comsub = slot + 1,
                obj = bag.id,
                op = IfButtonOp.Op2,
            )
            advance(ticks = 1)
            Assertions.assertEquals(1, player.inv.count(bag), "bags bought")
            Assertions.assertEquals(10, player.inv.count(minerals), "minerals left (30 - 20)")
        }

    /**
     * A bundle (stock column 6, ShopBundles): the Ticket Merchant's "Rune arrow (x50)" is 2,000
     * archery tickets for 50 arrows, and arrows aren't bought back.
     */
    @Test
    fun GameTestState.`the ticket merchant sells rune arrows fifty at a time`() =
        runGameTest(GenericShopsScript::class, ShopScript::class) {
            val tickets = obj("archery_ticket")
            val arrows = obj("rune_arrow")
            val merchant =
                npcTypes.values.first { it.internalName == "ranging_guild_ticket_exchange" }
            allocZoneCollision(TILE)
            player.teleport(TILE)
            player.inv[0] = InvObj(tickets, 2500)
            advance(ticks = 1)
            val npc = spawnNpc(TILE.translate(1, 0), merchant)
            player.opNpc1(npc)
            advance(ticks = 3)
            val shop = checkNotNull(player.openedShop) { "no shop open" }
            val slot = shop.inv.indexOfFirst { it?.id == arrows.id }
            check(slot != -1) { "no rune arrows in stock: ${shop.inv}" }
            val stockBefore = shop.inv[slot]!!.count
            player.ifButton(
                ShopComponents.shop_inv,
                comsub = slot + 1,
                obj = arrows.id,
                op = IfButtonOp.Op2,
            )
            advance(ticks = 1)
            Assertions.assertEquals(50, player.inv.count(arrows), "arrows bought")
            Assertions.assertEquals(500, player.inv.count(tickets), "tickets left (2500 - 2000)")
            Assertions.assertEquals(stockBefore - 1, shop.inv[slot]?.count, "one bundle of stock")
        }

    private fun GameTestScope.obj(name: String): UnpackedObjType =
        objTypes.values.first { it.internalName == name }

    private companion object {
        /** An empty test tile. */
        val TILE = CoordGrid(0, 50, 50, 10, 10)
    }
}
