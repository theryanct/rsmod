package org.rsmod.api.shops

import org.rsmod.game.entity.Player
import org.rsmod.game.inv.Inventory
import org.rsmod.game.type.obj.UnpackedObjType

/**
 * Listeners told about every successful gp-shop purchase (diary "buy X from Y" tasks): the
 * player, the shop's stock inv, the obj and how many were bought. Registered at startup.
 */
public object ShopBuyHooks {
    public fun interface Listener {
        public fun bought(player: Player, shop: Inventory, obj: UnpackedObjType, count: Int)
    }

    private val listeners = mutableListOf<Listener>()

    public fun register(listener: Listener) {
        listeners += listener
    }

    internal fun notify(player: Player, shop: Inventory, obj: UnpackedObjType, count: Int) {
        for (listener in listeners) listener.bought(player, shop, obj, count)
    }
}
