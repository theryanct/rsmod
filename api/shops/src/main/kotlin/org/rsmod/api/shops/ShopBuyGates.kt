package org.rsmod.api.shops

import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.concurrent.ConcurrentHashMap
import org.rsmod.game.entity.Player
import org.rsmod.game.shop.Shop
import org.rsmod.game.type.inv.InvType
import org.rsmod.game.type.obj.ObjType

/**
 * QUEST BLOCK 6b: quest-gated shop items (Ryan 2026-11-29 building blocks). OSRS keeps a gated
 * item on the shelf and refuses the purchase ("You need to complete X to buy that."), like the
 * skillcapes' 99 check. A quest injects this and registers a refusal for the obj (any shop):
 * ```
 * buyGates.register(objs.rune_platebody) { if (it.isQuestComplete(DRAGON_SLAYER)) null else ".." }
 * ```
 * The refusal returns the message to show, or null to allow. Checked before every buy amount
 * for every shop operation type (StandardShopOperations.buyRefusal). Whole-shop gates stay the
 * quest framework's ShopGates. Injected (one per injector: no static state).
 */
@Singleton
public class ShopBuyGates @Inject constructor() {
    // transient: refusals registered at startup (config, not per-player state).
    private val gates = ConcurrentHashMap<Pair<Int, Int>, (Player) -> String?>()

    /**
     * Refuse buying [obj] while [refusal] returns a message. [shopInv] limits it to one shop's
     * stock inv (null: every shop, e.g. rune platebody / dragon items).
     */
    public fun register(obj: ObjType, shopInv: InvType? = null, refusal: (Player) -> String?) {
        val key = (shopInv?.id ?: ANY_SHOP) to obj.id
        check(gates.putIfAbsent(key, refusal) == null) {
            val where = shopInv?.internalName ?: "any shop"
            "ShopBuyGates: two gates for obj ${obj.internalName} in $where"
        }
    }

    /** Why [player] can't buy [obj] from [shop], or null when they can. */
    public fun refusal(player: Player, shop: Shop, obj: ObjType): String? =
        (gates[shop.inv.type.id to obj.id] ?: gates[ANY_SHOP to obj.id])?.invoke(player)

    private companion object {
        const val ANY_SHOP = -1
    }
}
