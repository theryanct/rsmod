package org.rsmod.api.shops.operation

import jakarta.inject.Inject
import org.rsmod.api.market.MarketPrices
import org.rsmod.api.shops.ShopBuyGates
import org.rsmod.api.shops.restock.ShopRestockProcess
import org.rsmod.api.utils.format.formatAmount
import org.rsmod.events.EventBus
import org.rsmod.game.type.currency.CurrencyType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType

/**
 * The standard shop operations paid in [currency], an obj (stardust, tokkul, ...) instead of
 * coins: the same stock-dependent prices, buy gates, restock and sell-back rules.
 */
public class ObjCurrencyShopOperations(
    objTypes: ObjTypeList,
    restockProcess: ShopRestockProcess,
    marketPrices: MarketPrices,
    buyGates: ShopBuyGates,
    events: EventBus,
    private val currency: UnpackedObjType,
) : StandardGpShopOperations(objTypes, restockProcess, marketPrices, buyGates, events) {
    override val currencyObj: UnpackedObjType
        get() = currency

    // Authored (not Wiki): the wording, as the coin shop's with the currency's name.
    override fun currencyAmount(value: Int): String = "${value.formatAmount} ${currency.name.lowercase()}"

    // Authored (not Wiki).
    override val notEnoughCurrency: String
        get() = "You don't have enough ${currency.name.lowercase()}."
}

/**
 * Obj currencies, by data: a currency.sym row whose name is an obj's internal name (e.g.
 * `star_dust`) is paid in that obj. A shop names the currency and needs no code of its own.
 */
public class ObjCurrencyShops
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val restockProcess: ShopRestockProcess,
    private val marketPrices: MarketPrices,
    private val buyGates: ShopBuyGates,
    private val events: EventBus,
) {
    private val byName: Map<String, UnpackedObjType> by lazy {
        objTypes.values.filter { it.internalName != null }.associateBy { it.internalName!! }
    }

    /** The operations for [currency], or null when no obj has its name. */
    public fun forCurrency(currency: CurrencyType): ShopOperations? {
        val obj = currency.internalName?.let(byName::get) ?: return null
        return ObjCurrencyShopOperations(objTypes, restockProcess, marketPrices, buyGates, events, obj)
    }
}
