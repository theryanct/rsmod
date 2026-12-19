package org.rsmod.content.generic.shops

import jakarta.inject.Inject
import org.rsmod.api.config.refs.objs
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc2
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpc5
import org.rsmod.api.shops.ShopDirectory
import org.rsmod.api.shops.ShopPrices
import org.rsmod.api.shops.Shops
import org.rsmod.content.generic.shops.GenericShopData.ShopDef
import org.rsmod.content.generic.shops.GenericShopData.VendorDef
import org.rsmod.content.generic.shops.GenericShopData.VendorItem
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.ShopGates
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.fremenniktrials.FremennikTrials
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Opens the generated wiki shops from each shopkeeper's "Trade" op (prices use the store's wiki
 * sell/buy/delta multipliers, stored x10 like the `shop_*_percentage` npc params), and runs a small
 * buy dialogue from the "Talk-to" op of dialogue vendors such as bartenders.
 */
class GenericShopsScript
@Inject
constructor(
    private val shops: Shops,
    private val npcTypes: NpcTypeList,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onEvent<org.rsmod.api.shops.ShopBoughtEvent> {
            for ((key, task) in DIARY_BUYS) {
                val (inv, bought) = key
                if (GenericShopInvs.byName[inv]?.id == shop.type.id && obj.internalName == bought) {
                    diaries.complete(player, task)
                }
            }
        }
        for (shop in GenericShopData.shops) {
            val inv = GenericShopInvs.byName.getValue(shop.inv)
            for (def in shop.stock) {
                val price = def.price ?: continue
                ShopPrices.set(inv.id, GenericShopObjs.byName.getValue(def.obj).id, price)
            }
            ShopDirectory.register(shop.title) { openShop(shop) }
            for ((npcName, op) in shop.npcs) {
                val npc = GenericShopNpcs.byName.getValue(npcName)
                onNpcOp(npc, op, shop.title) { target ->
                    if (with(ShopGates) { shopAllowed(target) }) openShop(shop)
                }
            }
        }
        // Harry (Catherby): Talk-to is his transcript (the shop, the tiny net for a pet fish).
        with(QuestTalk) { default(npcTypes, HarryNpcs.harry) { harry(it) } }
        // Yrsa (Rellekka): her transcript after the Fremennik Trials (clothes, the shoe makeover).
        with(QuestTalk) { default(npcTypes, HarryNpcs.yrsa) { yrsa(it) } }
        // Betty (Port Sarim): her standard Talk-to when no quest (Hand in the Sand, Ethically
        // Acquired Antiquities) claims it.
        with(QuestTalk) { default(npcTypes, HarryNpcs.betty) { betty(it) } }
        for (vendor in GenericShopData.vendors) {
            val npc = GenericShopNpcs.byName.getValue(vendor.npc)
            // A Talk-to vendor goes through QuestTalk, so quests (e.g. the Barcrawl) can claim the
            // conversation; with no quest wanting it the vendor dialogue runs as before.
            if (
                vendor.op == 1 && npcTypes[npc].op.getOrNull(0).equals("Talk-to", ignoreCase = true)
            ) {
                with(QuestTalk) {
                    default(npcTypes, npc) { target -> vendorDialogue(target, vendor) }
                }
            } else {
                onNpcOp(npc, vendor.op, vendor.title) { target -> vendorDialogue(target, vendor) }
            }
        }
    }

    private fun ScriptContext.onNpcOp(
        npc: NpcType,
        op: Int,
        title: String,
        action: suspend ProtectedAccess.(Npc) -> Unit,
    ) {
        when (op) {
            1 -> onOpNpc1(npc) { this.action(it.npc) }
            2 -> onOpNpc2(npc) { this.action(it.npc) }
            3 -> onOpNpc3(npc) { this.action(it.npc) }
            4 -> onOpNpc4(npc) { this.action(it.npc) }
            5 -> onOpNpc5(npc) { this.action(it.npc) }
            else -> error("Invalid op $op for $npc in $title")
        }
    }

    private fun ProtectedAccess.openShop(shop: ShopDef) {
        val discount =
            shop.glovesDiscount?.takeIf { KaramjaGloves.all.any { invTotal(worn, it) > 0 } }
        shops.open(
            player = player,
            title = shop.title,
            shopInv = GenericShopInvs.byName.getValue(shop.inv),
            buyPercentage = (discount?.buyPercentage ?: shop.buyPercentage) / 10.0,
            sellPercentage = (discount?.sellPercentage ?: shop.sellPercentage) / 10.0,
            changePercentage = (discount?.changePercentage ?: shop.changePercentage) / 10.0,
            currency = GenericShopCurrencies.byName.getValue(shop.currency),
        )
        DIARY_SHOPS[shop.inv]?.let { diaries.complete(player, it) }
    }

    private companion object {
        const val TINY_NET_PRICE = 10
        val YRSA_LINES =
            listOf("Hey! They look great!", "Nice choice!", "Good call!", "I think they suit you!")

        /** Diary "view this shop" tasks, by the shop's stock inv. */
        val DIARY_SHOPS =
            mapOf(
                "hunting_shop_yanille" to DiaryTask.ArdyAleck,
                // Varrock Easy: "Browse Thessalia's store."
                "clotheshop" to DiaryTask.VarrockThessalia,
                // Falador Easy: "Browse Sarah's farm shop."
                "farming_shop_2" to DiaryTask.FaladorSarah,
                // Fremennik Easy: "Browse the Stonemason's shop." (Keldagrim)
                "poh_stonemason_shop" to DiaryTask.FremennikStonemason,
                // Kourend & Kebos Easy: "Browse the Warrens General Store." (its cache inv name).
                "roguesden_shop_skillcape_trimmed" to DiaryTask.KourendWarrensStore,
            )

        /** Diary "buy X from Y" tasks, by the shop's stock inv and the obj bought. */
        val DIARY_BUYS =
            mapOf(
                // Kandarin Easy: "Buy a candle from the candle maker in Catherby."
                ("candleshop" to "unlit_candle") to DiaryTask.KandarinCandle,
                // Lumbridge & Draynor Hard: "Purchase some Barrows gloves from the Lumbridge bank
                // chest" (only the full stock has them: the quest complete).
                ("hundred_rewardchest10" to "hundred_gauntlets_level_10") to
                    DiaryTask.LumbBarrowsGloves,
            )
    }

    /**
     * Transcript:Harry, standard dialogue. The bowl options show with a water or water-and-seaweed
     * fishbowl carried; the tiny net is 10 coins (Wiki "Tiny net"), the empty fish food box free.
     */
    /**
     * Wiki Transcript:Betty "Standard dialogue". Outside the quest-gated options (Ethically Acquired
     * Antiquities' notes, The Hand in the Sand's pink dye, which those quests' own talk handles), her
     * menu has only "Can I see your wares?", so it plays straight through.
     */
    private suspend fun ProtectedAccess.betty(npc: Npc) {
        startDialogue(npc) {
            chatNpc(happy, "Hello again. What can I do for you?")
            chatPlayer(quiz, "Can I see your wares?")
            chatNpc(happy, "Of course.")
        }
        GenericShopData.shops.firstOrNull { it.inv == "magicshop" }?.let { openShop(it) }
    }

    private suspend fun ProtectedAccess.harry(npc: Npc) {
        val water = carries(HarryRefs.fishbowl_water)
        val weed = carries(HarryRefs.fishbowl_water_weed)
        var shop = false
        startDialogue(npc) {
            chatNpc(
                happy,
                "Welcome, you can buy fishing equipment at my store. We'll also give you a good price for any fish that you catch.",
            )
            val pick =
                if (water || weed) {
                    choice4(
                        "Let's see what you've got then.",
                        0,
                        "Can I get a fish for this bowl?",
                        1,
                        "Do you have any fishfood?",
                        2,
                        "Sorry, I'm not interested.",
                        3,
                    )
                } else {
                    choice2("Let's see what you've got then.", 0, "Sorry, I'm not interested.", 3)
                }
            when (pick) {
                0 -> shop = true
                1 -> {
                    chatPlayer(quiz, "Can I get a fish for this bowl?")
                    if (!weed) {
                        chatNpc(neutral, "Sorry, you need to put some seaweed into the bowl first.")
                        chatPlayer(quiz, "Seaweed?")
                        chatNpc(
                            neutral,
                            "Yes, the fish seem to like it. Come and see me when you have put some in the bowl.",
                        )
                        return@startDialogue
                    }
                    chatNpc(happy, "Yes you can!")
                    chatNpc(
                        neutral,
                        "I can see that you have a nicely filled fishbowl there to use, and you can catch a fish from my aquarium if you want.",
                    )
                    chatNpc(
                        neutral,
                        "You will need a special net to do this though, and I sell them for 10 gold.",
                    )
                    if (choice2("I'll take it!", true, "No thanks, later maybe", false)) {
                        chatPlayer(happy, "I'll take it!")
                        if (access.invTotal(access.inv, objs.coins) < TINY_NET_PRICE) {
                            chatNpc(
                                neutral,
                                "Well, I'll be happy to give you the net once you have the cash, but not before!",
                            )
                            return@startDialogue
                        }
                        access.invDel(access.inv, objs.coins, TINY_NET_PRICE)
                        access.invAdd(access.inv, HarryRefs.tiny_net)
                        chatNpc(happy, "Here you go!")
                    } else {
                        chatPlayer(neutral, "No thanks, later maybe.")
                    }
                }
                2 -> {
                    chatPlayer(quiz, "Do you have any fishfood?")
                    chatNpc(
                        neutral,
                        "Sorry, I'm all out. I used up the last of it feeding the fish in the aquarium.",
                    )
                    chatNpc(
                        neutral,
                        "I have some empty boxes though, they have the ingredients written on the back. I'm sure if you pick up a pestle and mortar you will be able to make your own.",
                    )
                    access.invAdd(access.inv, HarryRefs.empty_fishfood_box)
                    chatNpc(happy, "Here. I can hardly charge you for an empty box.")
                }
                else -> chatPlayer(neutral, "Sorry, I'm not interested.")
            }
        }
        if (shop)
            GenericShopData.shops.firstOrNull { it.inv == "fishingshop" }?.let { openShop(it) }
    }

    /**
     * Transcript:Yrsa. Before the Fremennik Trials she won't serve an outerlander. "I'd like to
     * change my shoes" is the shoe makeover (Fremennik Easy: "Change your boots at Yrsa's Shoe
     * Store."). Simplified (Authored, not Wiki): the makeover catalogue isn't built; the change
     * counts as made and one of her four lines follows.
     */
    private suspend fun ProtectedAccess.yrsa(npc: Npc) {
        if (!player.isQuestComplete(FremennikTrials.FREMENNIK_TRIALS)) {
            startDialogue(npc) {
                chatPlayer(happy, "Hello!")
                chatNpc(
                    neutral,
                    "I'm sorry outerlander, I cannot sell you any clothes. Our customs forbid it.",
                )
            }
            return
        }
        var shop = false
        startDialogue(npc) {
            chatNpc(
                happy,
                "Hi. You wanted to buy some clothes? Or did you want to makeover your shoes?",
            )
            when (
                choice3(
                    "I'd like to buy some clothes",
                    0,
                    "I'd like to change my shoes",
                    1,
                    "Neither thanks",
                    2,
                )
            ) {
                0 -> shop = true
                1 -> {
                    chatNpc(
                        happy,
                        "It's free to change your shoes here. You can choose a colour as well as a style, since I'm also stocking boots imported from the elven lands.",
                    )
                    chatNpc(happy, "Just select the model you would like from this catalogue.")
                    diaries.complete(player, DiaryTask.FremennikBoots)
                    val line = YRSA_LINES[access.random.of(0, YRSA_LINES.size - 1)]
                    chatNpc(happy, line)
                    chatPlayer(happy, "Thanks!")
                }
                else -> {
                    chatPlayer(neutral, "Neither thanks.")
                    chatNpc(neutral, "As you wish.")
                }
            }
        }
        if (shop)
            GenericShopData.shops
                .firstOrNull { it.title == "Yrsa's Accoutrements" }
                ?.let { openShop(it) }
    }

    private suspend fun ProtectedAccess.vendorDialogue(npc: Npc, vendor: VendorDef) {
        val items = vendor.items
        val labels = items.map { "${it.label} - ${it.price} coin" + if (it.price == 1) "" else "s" }
        val none = "Nothing, thanks."
        var chosen = -1
        startDialogue(npc) {
            chatNpc(happy, "What can I get you?")
            chosen =
                when (labels.size) {
                    1 -> choice2(labels[0], 0, none, -1)
                    2 -> choice3(labels[0], 0, labels[1], 1, none, -1)
                    3 -> choice4(labels[0], 0, labels[1], 1, labels[2], 2, none, -1)
                    else ->
                        choice5(labels[0], 0, labels[1], 1, labels[2], 2, labels[3], 3, none, -1)
                }
            if (chosen < 0) {
                chatPlayer(neutral, none)
            }
        }
        if (chosen >= 0) {
            buy(npc, items[chosen])
        }
    }

    private suspend fun ProtectedAccess.buy(npc: Npc, item: VendorItem) {
        if (invTotal(player.inv, objs.coins) < item.price) {
            startDialogue(npc) { chatNpc(sad, "Sorry, you don't have enough coins for that.") }
            return
        }
        val obj = GenericShopObjs.byName.getValue(item.obj)
        val add = invAdd(player.inv, obj, count = 1)
        if (add.failure) {
            player.mes("You don't have enough inventory space.")
            return
        }
        val pay = invDel(player.inv, objs.coins, count = item.price)
        if (pay.failure) {
            invDel(player.inv, obj, count = 1)
            player.mes("You don't have enough coins.")
            return
        }
        startDialogue(npc) { chatNpc(happy, "There you go.") }
    }
}

internal object HarryRefs : org.rsmod.api.type.refs.obj.ObjReferences() {
    val fishbowl_water = find("fishbowl_water")
    val fishbowl_water_weed = find("fishbowl_water_weed")
    val tiny_net = find("tiny_net")
    val empty_fishfood_box = find("empty_fishfood_box")
}

internal object HarryNpcs : org.rsmod.api.type.refs.npc.NpcReferences() {
    val harry = find("harry")
    val yrsa = find("viking_clothing_shopkeeper")
    val betty = find("betty")
}
