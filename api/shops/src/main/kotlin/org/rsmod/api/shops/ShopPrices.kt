package org.rsmod.api.shops

import org.rsmod.game.shop.Shop
import org.rsmod.game.type.obj.UnpackedObjType

/**
 * Fixed Wiki prices for items whose shop price isn't their cache value (reward shops: Belona's bag
 * full of gems is 20 unidentified minerals, its cache value 40). Set by shop data at startup, keyed
 * by the shop's inv; the stock-dependent price rules then apply to this base instead of the cost.
 */
public object ShopPrices {
    private val prices = HashMap<Long, Int>()

    public fun set(inv: Int, obj: Int, price: Int) {
        prices[key(inv, obj)] = price
    }

    /** [type]'s base price in [shop]: its fixed price there, else its cache value. */
    public fun baseCost(shop: Shop, type: UnpackedObjType): Int =
        prices[key(shop.inv.type.id, type.id)] ?: type.cost

    private fun key(inv: Int, obj: Int): Long =
        (inv.toLong() shl 32) or (obj.toLong() and 0xFFFFFFFFL)
}
