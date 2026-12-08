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

    private fun GameTestScope.obj(name: String): UnpackedObjType =
        objTypes.values.first { it.internalName == name }

    private companion object {
        /** An empty test tile. */
        val TILE = CoordGrid(0, 50, 50, 10, 10)
    }
}
