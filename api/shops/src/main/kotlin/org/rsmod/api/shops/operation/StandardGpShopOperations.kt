package org.rsmod.api.shops.operation

import jakarta.inject.Inject
import kotlin.math.max
import kotlin.math.min
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.params
import org.rsmod.api.invtx.invTransaction
import org.rsmod.api.invtx.select
import org.rsmod.api.market.MarketPrices
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.output.objExamine
import org.rsmod.api.player.stat.Skillcapes
import org.rsmod.api.shops.ShopBundles
import org.rsmod.api.shops.ShopBuyGates
import org.rsmod.api.shops.ShopPrices
import org.rsmod.api.shops.cost.StandardGpCostCalculations
import org.rsmod.api.shops.restock.ShopRestockProcess
import org.rsmod.api.utils.format.formatAmount
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.Inventory
import org.rsmod.game.shop.Shop
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.objtx.TransactionResult

private typealias CostCalculation = StandardGpCostCalculations

/**
 * Shop operations paid in coins. [ObjCurrencyShopOperations] reuses them for any other obj currency
 * (stardust, tokkul, ...) by overriding [currencyObj] and the currency wording.
 */
public open class StandardGpShopOperations
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val restockProcess: ShopRestockProcess,
    private val marketPrices: MarketPrices,
    private val buyGates: ShopBuyGates,
    private val events: org.rsmod.events.EventBus,
) : StandardShopOperations {
    protected open val currencyObj: UnpackedObjType by lazy { objTypes[objs.coins] }

    /** "1 coin" / "2,000 coins": an amount of the currency, as the shop messages print it. */
    protected open fun currencyAmount(value: Int): String =
        if (value == 1) "1 coin" else "${value.formatAmount} coins"

    protected open val notEnoughCurrency: String
        get() = NOT_ENOUGH_COINS

    override fun examineShopValue(player: Player, shop: Shop, slot: Int) {
        val obj = shop.inv[slot] ?: return
        val objType = objTypes[obj]
        if (shop.isFree) {
            player.mes("${objType.name}: free.")
            return
        }

        val shopInitialObjCount = shop.inv.initialStockCount(obj)
        val value =
            CostCalculation.calculateShopSellSingleValue(
                initialStock = shopInitialObjCount,
                currentStock = obj.count,
                baseCost = ShopPrices.baseCost(shop, objType),
                sellPercentage = shop.sellPercentage,
                changePercentage = shop.changePercentage,
            )

        val bundle = ShopBundles.size(shop, objType)
        val name = if (bundle > 1) "${objType.name} (x$bundle)" else objType.name
        player.mes("$name: currently costs ${currencyAmount(value)}.")
    }

    /**
     * Skillcapes and hoods need 99 in their skill (trimmed: a second 99 too; wearing was already
     * gated, buying was not); QUEST BLOCK 6b quest-gated items stay on the shelf, buying refused.
     */
    override fun buyRefusal(player: Player, shop: Shop, slot: Int): String? {
        val obj = shop.inv[slot] ?: return null
        val objType = objTypes[obj]
        return Skillcapes.buyRefusal(player, objType) ?: buyGates.refusal(player, shop, objType)
    }

    override fun shopBuy(player: Player, sideInv: Inventory, shop: Shop, slot: Int, request: Int) {
        val shopInv = shop.inv
        val obj = shopInv[slot] ?: return
        val objType = objTypes[obj]

        val initialPurchaseRequest = min(shopInv.count(obj, objType), request)
        if (initialPurchaseRequest == 0) {
            player.mes("That item is currently out of stock.")
            return
        }

        val shopInitialObjCount = shopInv.initialStockCount(obj)
        val availableCurrencyCount = sideInv.count(currencyObj)
        if (shop.isFree) {
            freeBuy(player, sideInv, shop, slot, initialPurchaseRequest)
            return
        }
        // A bundle (ShopBundles): each stock unit bought gives [bundle] of the obj.
        val bundle = ShopBundles.size(shop, objType)
        val cappedRequest =
            if (objType.isStackable) {
                min((Int.MAX_VALUE - sideInv.count(objType)) / bundle, initialPurchaseRequest)
            } else {
                min(sideInv.freeSpace() / bundle, initialPurchaseRequest)
            }

        val (finalPurchaseCount, totalCost, firstObjPrice) =
            CostCalculation.calculateShopSellBulkParameters(
                initialStock = shopInitialObjCount,
                currentStock = obj.count,
                baseCost = ShopPrices.baseCost(shop, objType),
                requestedCount = max(1, cappedRequest),
                availableCurrency = availableCurrencyCount,
                sellPercentage = shop.sellPercentage,
                changePercentage = shop.changePercentage,
            )
        val finalPurchaseCost = max(totalCost, firstObjPrice)

        val transaction =
            player.invTransaction(sideInv) {
                val inv = select(sideInv)
                val shop = select(shopInv)
                delete {
                    this.from = inv
                    this.obj = currencyObj.id
                    this.strictCount = finalPurchaseCost
                }
                delete {
                    this.from = shop
                    this.obj = obj.id
                    this.strictCount = finalPurchaseCount
                }
                insert {
                    this.into = inv
                    this.obj = obj.id
                    this.strictCount = finalPurchaseCount * bundle
                }
            }

        val success = transaction.success
        val currencyDel = transaction.results[0]
        val stockObjAdd = transaction.results.getOrNull(2)

        val message =
            when {
                currencyDel == TransactionResult.ObjNotFound -> notEnoughCurrency
                currencyDel == TransactionResult.NotEnoughObjCount -> notEnoughCurrency
                stockObjAdd == TransactionResult.NotEnoughSpace -> NOT_ENOUGH_INV_SPACE
                success && finalPurchaseCount < initialPurchaseRequest -> {
                    if (availableCurrencyCount <= finalPurchaseCost) {
                        notEnoughCurrency
                    } else {
                        NOT_ENOUGH_INV_SPACE
                    }
                }
                else -> null
            }
        if (success && finalPurchaseCount > 0) {
            events.publish(
                org.rsmod.api.shops.ShopBoughtEvent(
                    player,
                    shopInv,
                    objType,
                    finalPurchaseCount * bundle,
                )
            )
        }
        message?.let(player::mes)

        if (success) {
            restockProcess += shopInv
        }

        if (shopInv[slot] == null) {
            shopInv.resetDefaultStockItem(slot, objType)
        }
    }

    /**
     * A free shop (sell percentage 0; e.g. team-minigame rewards, which this server hands out at no
     * cost): take up to [request] with no coins, limited only by inventory space.
     */
    private fun freeBuy(player: Player, sideInv: Inventory, shop: Shop, slot: Int, request: Int) {
        val shopInv = shop.inv
        val obj = shopInv[slot] ?: return
        val objType = objTypes[obj]
        val bundle = ShopBundles.size(shop, objType)
        val count =
            if (objType.isStackable) {
                min((Int.MAX_VALUE - sideInv.count(objType)) / bundle, request)
            } else {
                min(sideInv.freeSpace() / bundle, request)
            }
        if (count <= 0) {
            player.mes(NOT_ENOUGH_INV_SPACE)
            return
        }
        val transaction =
            player.invTransaction(sideInv) {
                val inv = select(sideInv)
                val shop = select(shopInv)
                delete {
                    this.from = shop
                    this.obj = obj.id
                    this.strictCount = count
                }
                insert {
                    this.into = inv
                    this.obj = obj.id
                    this.strictCount = count * bundle
                }
            }
        if (transaction.success) {
            restockProcess += shopInv
        } else {
            player.mes(NOT_ENOUGH_INV_SPACE)
        }
        if (shopInv[slot] == null) {
            shopInv.resetDefaultStockItem(slot, objType)
        }
    }

    private val Shop.isFree: Boolean
        get() = sellPercentage <= 0.0

    /**
     * Resets the count of a default stock obj to zero when it's sold out, instead of removing it
     * from the inventory. Applies only if [slot] is within the original stock indices
     * ([org.rsmod.game.type.inv.UnpackedInvType.stock]).
     */
    private fun Inventory.resetDefaultStockItem(slot: Int, objType: ObjType) {
        val defaultStockIndices = type.stock?.indices ?: return
        if (slot in defaultStockIndices) {
            this[slot] = InvObj(objType, count = 0)
        }
    }

    override fun examineInvValue(player: Player, sideInv: Inventory, shop: Shop, slot: Int) {
        val obj = sideInv[slot] ?: return
        val uncert = objTypes.uncert(obj)
        val objType = objTypes[uncert]

        val tradeable = objType.tradeable || objType.stockmarket
        if (!tradeable) {
            player.mes("You can't sell this item.")
            return
        }

        val saleRestricted = objType.param(params.shop_sale_restricted)
        if (saleRestricted) {
            player.mes("You can't sell this item to a shop.")
            return
        }

        val shopInv = shop.inv
        if (!shopInv.type.allStock && objType !in shopInv) {
            player.mes("You can't sell this item to this shop.")
            return
        }

        val shopCurrentObjCount = shopInv.count(objType)
        val shopInitialObjCount = shopInv.initialStockCount(objType)
        val value =
            CostCalculation.calculateShopBuySingleValue(
                initialStock = shopInitialObjCount,
                currentStock = shopCurrentObjCount,
                baseCost = ShopPrices.baseCost(shop, objType),
                buyPercentage = shop.buyPercentage,
                changePercentage = shop.changePercentage,
            )

        player.mes("${objType.name}: shop will buy for ${currencyAmount(value)}.")
    }

    override fun invSell(player: Player, sideInv: Inventory, shop: Shop, slot: Int, request: Int) {
        if (shop.isFree) {
            player.mes("This shop doesn't buy items.")
            return
        }
        val obj = sideInv[slot] ?: return
        val objType = objTypes[obj]
        val uncertType = objTypes.uncert(objType)

        val tradeable = uncertType.tradeable || uncertType.stockmarket
        if (!tradeable) {
            player.mes("You can't sell this item.")
            return
        }

        val saleRestricted = uncertType.param(params.shop_sale_restricted)
        if (saleRestricted) {
            player.mes("You can't sell this item to a shop.")
            return
        }

        // Bundled stock (ShopBundles) is priced per bundle: one sold back would pay for a whole
        // bundle. Authored refusal (the Wiki's bundle stores buy nothing).
        if (ShopBundles.size(shop, uncertType) > 1) {
            player.mes("You can't sell this item to this shop.")
            return
        }

        val shopInv = shop.inv
        if (!shopInv.type.allStock && uncertType !in shopInv) {
            player.mes("You can't sell this item to this shop.")
            return
        }

        val invCappedRequest = min(sideInv.count(obj, objType), request)
        if (invCappedRequest == 0) {
            return
        }
        val shopCurrentObjCount = shopInv.count(uncertType)
        val shopInitialObjCount = shopInv.initialStockCount(uncertType)

        val currencyCount = sideInv.count(currencyObj)
        val cappedRequest = min(Int.MAX_VALUE - shopCurrentObjCount, invCappedRequest)

        val (count, payment) =
            CostCalculation.calculateShopBuyBulkParameters(
                initialStock = shopInitialObjCount,
                currentStock = shopCurrentObjCount,
                baseCost = ShopPrices.baseCost(shop, uncertType),
                requestedCount = max(1, cappedRequest),
                currencyCap = Int.MAX_VALUE - currencyCount,
                buyPercentage = shop.buyPercentage,
                changePercentage = shop.changePercentage,
            )

        val transaction =
            player.invTransaction(sideInv) {
                val inv = select(sideInv)
                val shop = select(shop.inv)
                delete {
                    this.from = inv
                    this.obj = obj.id
                    this.strictCount = count
                }
                insert {
                    this.into = shop
                    this.obj = uncertType.id
                    this.strictCount = count
                }
                if (payment > 0) {
                    insert {
                        this.into = inv
                        this.obj = currencyObj.id
                        this.strictCount = payment
                    }
                }
            }

        if (transaction.success) {
            restockProcess += shopInv
        }
    }

    override fun examineDesc(player: Player, inv: Inventory, shop: Shop, slot: Int) {
        val obj = inv[slot] ?: return
        val type = objTypes[obj]
        val marketPrice = marketPrices[type] ?: 0
        player.objExamine(type, obj.count, marketPrice)
    }

    private fun Inventory.initialStockCount(obj: InvObj): Int = initialStockCount(obj.id)

    private fun Inventory.initialStockCount(type: ObjType): Int = initialStockCount(type.id)

    private fun Inventory.initialStockCount(obj: Int): Int {
        val startStock = type.stock ?: return 0
        for (i in startStock.indices) {
            val stock = startStock[i] ?: continue
            if (stock.obj == obj) {
                return stock.count
            }
        }
        return 0
    }

    public companion object {
        public const val NOT_ENOUGH_COINS: String = "You don't have enough coins."
        public const val NOT_ENOUGH_INV_SPACE: String = "You don't have enough inventory space."
    }
}
