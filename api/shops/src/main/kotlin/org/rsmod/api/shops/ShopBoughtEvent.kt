package org.rsmod.api.shops

import org.rsmod.events.UnboundEvent
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.Inventory
import org.rsmod.game.type.obj.UnpackedObjType

/** Published after a gp-shop purchase: [count] of [obj] bought from [shop]'s stock inv. */
public class ShopBoughtEvent(
    public val player: Player,
    public val shop: Inventory,
    public val obj: UnpackedObjType,
    public val count: Int,
) : UnboundEvent
