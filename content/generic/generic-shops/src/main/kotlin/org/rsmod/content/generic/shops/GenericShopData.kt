package org.rsmod.content.generic.shops

/**
 * Shops generated from OSRS Wiki store pages: `shops.tsv` (coin shops, by
 * `tools/shops/wiki_shops_to_tsv.py`) and `currency_shops.tsv` (shops paid in an obj currency, by
 * `tools/shops/wiki_currency_shops_to_tsv.py`; the shop row's 9th column names the currency.sym
 * currency, default `standard_gp`):
 * - **shops** name a cache shop inv, its stock (by internal obj name) and the shopkeeper npcs with
 *   the op slot of their "Trade" option;
 * - **aliases** (`manual_shops.tsv`: `alias <npc> <op> <store title>`) add a Trade npc to a store
 *   defined elsewhere, e.g. a general store's shop assistant (same inv, same stock);
 * - **vendors** are dialogue shops (e.g. bartenders): an npc whose "Talk-to" op offers a few
 *   fixed-price items.
 */
internal object GenericShopData {
    /**
     * [price]: a fixed Wiki price (optional 5th stock column, `-` for none), else the obj's cache
     * value; [bundle]: how many one stock unit gives (optional 6th column, the Wiki's "(x50)").
     */
    class StockDef(
        val obj: String,
        val count: Int,
        val restockCycles: Int,
        val price: Int? = null,
        val bundle: Int = 1,
    )

    class ShopDef(
        val inv: String,
        val size: Int,
        val general: Boolean,
        val sellPercentage: Int,
        val buyPercentage: Int,
        val changePercentage: Int,
        val title: String,
        val currency: String,
        val npcs: List<Pair<String, Int>>,
        val stock: List<StockDef>,
        /** The Wiki's "Karamja gloves" price tab (TzHaar, Gabooty): used while any are worn. */
        val glovesDiscount: Discount? = null,
    )

    /** Alternative sell/buy/delta percentages (x10, as the shop row). */
    class Discount(val sellPercentage: Int, val buyPercentage: Int, val changePercentage: Int)

    class VendorItem(val obj: String, val price: Int, val label: String)

    class VendorDef(val npc: String, val op: Int, val title: String, val items: List<VendorItem>)

    private val FILES = listOf("shops.tsv", "currency_shops.tsv", "manual_shops.tsv")
    private const val STANDARD_GP = "standard_gp"

    private class Parsed(val shops: List<ShopDef>, val vendors: List<VendorDef>)

    private val parsed: Parsed by lazy { load() }

    val shops: List<ShopDef>
        get() = parsed.shops

    val vendors: List<VendorDef>
        get() = parsed.vendors

    private fun load(): Parsed {
        val lines =
            FILES.flatMap { file ->
                val input =
                    GenericShopData::class.java.getResourceAsStream(file)
                        ?: error("Generic shop resource not found: $file")
                input.bufferedReader().use { it.readLines() } + ""
            }
        val shops = ArrayList<ShopDef>()
        val vendors = ArrayList<VendorDef>()

        var shopHeader: List<String>? = null
        var vendorHeader: List<String>? = null
        var npcs = ArrayList<Pair<String, Int>>()
        var stock = ArrayList<StockDef>()
        var items = ArrayList<VendorItem>()
        var discount: Discount? = null
        val aliases = ArrayList<Triple<String, Int, String>>()

        fun flush() {
            val s = shopHeader
            if (s != null) {
                shops.add(
                    ShopDef(
                        inv = s[1],
                        size = s[2].toInt(),
                        general = s[3] == "1",
                        sellPercentage = s[4].toInt(),
                        buyPercentage = s[5].toInt(),
                        changePercentage = s[6].toInt(),
                        title = s[7],
                        currency = s.getOrNull(8) ?: STANDARD_GP,
                        npcs = npcs,
                        stock = stock,
                        glovesDiscount = discount,
                    )
                )
            }
            val v = vendorHeader
            if (v != null) {
                vendors.add(VendorDef(npc = v[1], op = v[2].toInt(), title = v[3], items = items))
            }
            shopHeader = null
            vendorHeader = null
            npcs = ArrayList()
            stock = ArrayList()
            discount = null
            items = ArrayList()
        }

        for (raw in lines) {
            val line = raw.trimEnd()
            if (line.isBlank() || line.startsWith("#")) {
                continue
            }
            val parts = line.split('\t')
            when (parts[0]) {
                "shop" -> {
                    flush()
                    shopHeader = parts
                }
                "vendor" -> {
                    flush()
                    vendorHeader = parts
                }
                "npc" -> npcs.add(parts[1] to parts[2].toInt())
                "stock" ->
                    stock.add(
                        StockDef(
                            parts[1],
                            parts[2].toInt(),
                            parts[3].toInt(),
                            parts.getOrNull(4)?.takeIf { it != "-" }?.toInt(),
                            parts.getOrNull(5)?.toInt() ?: 1,
                        )
                    )
                "item" -> items.add(VendorItem(parts[1], parts[2].toInt(), parts[3]))
                "discount" -> {
                    check(parts[1] == "karamja_gloves") { "Unknown shop discount: $raw" }
                    discount = Discount(parts[2].toInt(), parts[3].toInt(), parts[4].toInt())
                }
                "alias" -> aliases.add(Triple(parts[1], parts[2].toInt(), parts[3]))
                else -> error("Unknown generic shop line: $raw")
            }
        }
        flush()
        for ((npc, op, title) in aliases) {
            val index = shops.indexOfFirst { it.title == title }
            check(index >= 0) { "Generic shop alias $npc: no store titled \"$title\"" }
            val shop = shops[index]
            shops[index] =
                ShopDef(
                    shop.inv,
                    shop.size,
                    shop.general,
                    shop.sellPercentage,
                    shop.buyPercentage,
                    shop.changePercentage,
                    shop.title,
                    shop.currency,
                    shop.npcs + (npc to op),
                    shop.stock,
                    shop.glovesDiscount,
                )
        }
        return Parsed(shops, vendors)
    }
}
