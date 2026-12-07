package org.rsmod.content.quests.playthrough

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
import org.rsmod.content.skills.mining.scripts.Motherlode
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid

/**
 * Prospector Percy's Nugget Shop (Wiki): his Trade op opens the shop interface, paid in golden
 * nuggets at the Wiki prices (a prospector helmet is 40). Percy is spawned beside the player on an
 * empty test tile and traded with through the real npc op.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MotherlodeNuggetShopTest {
    @Test
    fun GameTestState.`golden nuggets buy a prospector helmet from percy's shop`() =
        runGameTest(GenericShopsScript::class, ShopScript::class, Motherlode::class) {
            val nugget = obj("motherlode_nugget")
            val helmet = obj("motherlode_reward_hat")
            openPercyShop(nuggets = 45)
            buy(helmet)
            Assertions.assertEquals(1, player.inv.count(helmet), "helmets bought")
            Assertions.assertEquals(5, player.inv.count(nugget), "nuggets left (45 - 40)")
        }

    @Test
    fun GameTestState.`too few golden nuggets buy nothing`() =
        runGameTest(GenericShopsScript::class, ShopScript::class, Motherlode::class) {
            val nugget = obj("motherlode_nugget")
            val helmet = obj("motherlode_reward_hat")
            openPercyShop(nuggets = 39)
            buy(helmet)
            Assertions.assertEquals(0, player.inv.count(helmet), "helmets bought")
            Assertions.assertEquals(39, player.inv.count(nugget), "nuggets kept")
        }

    private fun GameTestScope.obj(name: String): UnpackedObjType =
        objTypes.values.first { it.internalName == name }

    private fun GameTestScope.openPercyShop(nuggets: Int) {
        val percy = npcTypes.values.first { it.internalName == "motherlode_percy" }
        allocZoneCollision(TILE)
        player.teleport(TILE)
        player.inv[0] = InvObj(obj("motherlode_nugget"), nuggets)
        advance(ticks = 1)
        val npc = spawnNpc(TILE.translate(1, 0), percy)
        player.opNpc3(npc)
        advance(ticks = 3)
        assertTrue(player.ui.containsModal(ShopInterfaces.shop_main)) { "Trade opened the shop interface" }
        val shop = checkNotNull(player.openedShop) { "no shop open" }
        check(shop.inv.any { it != null }) { "Percy's shop has no stock" }
    }

    private fun GameTestScope.buy(obj: UnpackedObjType) {
        val shop = checkNotNull(player.openedShop)
        val slot = shop.inv.indexOfFirst { it?.id == obj.id }
        check(slot != -1) { "${obj.internalName} not in Percy's stock: ${shop.inv}" }
        player.ifButton(ShopComponents.shop_inv, comsub = slot + 1, obj = obj.id, op = IfButtonOp.Op2)
        advance(ticks = 1)
    }

    private companion object {
        /** An empty test tile. */
        val TILE = CoordGrid(0, 50, 50, 10, 10)
    }
}
