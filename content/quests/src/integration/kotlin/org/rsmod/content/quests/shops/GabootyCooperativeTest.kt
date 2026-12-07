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
 * Gabooty's Tai Bwo Wannai Cooperative (Wiki), paid in trading sticks: his Trade-Co-op op opens
 * it; it buys the semi-precious gems for sticks (the machete's only stick source) and sells
 * machetes for them. Gabooty is spawned beside the player on an empty test tile.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GabootyCooperativeTest {
    @Test
    fun GameTestState.`gabooty's co-op buys an uncut opal for trading sticks`() =
        runGameTest(GenericShopsScript::class, ShopScript::class) {
            val opal = obj("uncut_opal")
            val sticks = obj("village_trade_sticks")
            openCoop { player.inv[0] = InvObj(opal, 1) }
            player.ifButton(ShopComponents.shop_side_inv, comsub = 0, obj = opal.id, op = IfButtonOp.Op2)
            advance(ticks = 1)
            Assertions.assertEquals(0, player.inv.count(opal), "opal sold")
            Assertions.assertTrue(player.inv.count(sticks) > 0, "paid in trading sticks")
        }

    @Test
    fun GameTestState.`trading sticks buy an opal machete from gabooty's co-op`() =
        runGameTest(GenericShopsScript::class, ShopScript::class) {
            val sticks = obj("village_trade_sticks")
            val machete = obj("machette_opal")
            openCoop { player.inv[0] = InvObj(sticks, 100_000) }
            val shop = checkNotNull(player.openedShop)
            val slot = shop.inv.indexOfFirst { it?.id == machete.id }
            check(slot != -1) { "no opal machete in the co-op: ${shop.inv}" }
            player.ifButton(ShopComponents.shop_inv, comsub = slot + 1, obj = machete.id, op = IfButtonOp.Op2)
            advance(ticks = 1)
            Assertions.assertEquals(1, player.inv.count(machete), "machetes bought")
            Assertions.assertTrue(player.inv.count(sticks) < 100_000, "paid in trading sticks")
        }

    private fun GameTestScope.obj(name: String): UnpackedObjType =
        objTypes.values.first { it.internalName == name }

    private fun GameTestScope.openCoop(fill: GameTestScope.() -> Unit) {
        val gabooty = npcTypes.values.first { it.internalName == "tbwcu_gabooty" }
        allocZoneCollision(TILE)
        player.teleport(TILE)
        fill()
        advance(ticks = 1)
        val npc = spawnNpc(TILE.translate(1, 0), gabooty)
        // Op 3 is "Trade-Co-op" (op 4 "Trade-Drinks").
        player.opNpc3(npc)
        advance(ticks = 3)
        assertTrue(player.ui.containsModal(ShopInterfaces.shop_main)) { "Trade-Co-op opened the shop interface" }
        checkNotNull(player.openedShop) { "no shop open" }
    }

    private companion object {
        /** An empty test tile. */
        val TILE = CoordGrid(0, 50, 50, 10, 10)
    }
}
