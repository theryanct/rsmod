package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.objs
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.shops.ShopScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.locs.banks.BankBooth
import org.rsmod.content.generic.shops.GenericShopsScript
import org.rsmod.content.interfaces.ge.scripts.GrandExchangeScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.recipefordisaster.CulinaromancersChest
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid

/**
 * The Culinaromancer's Chest (Wiki), clicked through its real ops in the castle cellar. The council
 * is freed by setting the subquests' end states: the chest's stock per member is what is tested, not
 * the subquests. Stock counts, prices and the two unlock rules are the Wiki page's.
 */
@Execution(ExecutionMode.SAME_THREAD)
class CulinaromancersChestTest {
    @Test
    fun GameTestState.`the food stock grows with each council member freed`() = chest {
        val cheese = objId("cheese")
        for (freed in 0..COUNCIL.size) {
            free(freed)
            use("Buy-food")
            server("food with $freed freed", keepModal = true) {
                val stock = stock(it)
                assertEquals(21, stock.size, "items with $freed freed")
                assertEquals(CHEESE[freed], stock[cheese], "cheese with $freed freed")
            }
        }
        setVarbit(MAIN, COMPLETE)
        use("Buy-food")
        server("the full food stock", keepModal = true) { assertEquals(50, stock(it)[cheese], "cheese") }
    }

    /** One pair of gloves and one weapon per member; the tenth pair waits for the whole quest. */
    @Test
    fun GameTestState.`each council member freed adds one pair of gloves and one weapon`() = chest {
        for (freed in 0..COUNCIL.size) {
            val expected = itemStock(tiers = freed + 1, gloves = 30, weapons = 5)
            free(freed)
            use("Buy-items")
            server("items with $freed freed", keepModal = true) { assertEquals(expected, stock(it), "$freed freed") }
        }
    }

    /** The whole council freed (3), then the final fight open (4): still no Barrows gloves. */
    @Test
    fun GameTestState.`barrows gloves can't be bought before the finale`() = chest {
        val barrows = objId(BARROWS)
        val dragon = objId(DRAGON)
        for (main in listOf(FROZEN, FINAL_FIGHT)) {
            free(COUNCIL.size, main)
            use("Buy-items")
            server("no Barrows gloves at main var $main", keepModal = true) {
                assertEquals(true, dragon in stock(it), "dragon gloves at $main")
                assertEquals(false, barrows in stock(it), "Barrows gloves at $main")
            }
        }
    }

    /** 130% of 100,000 coins; "Purchase some Barrows gloves" (Lumbridge & Draynor Hard). */
    @Test
    fun GameTestState.`with the quest complete barrows gloves cost 130,000 and tick the diary`() = chest {
        val expected = itemStock(tiers = 10, gloves = 60, weapons = 10)
        val diaries = AchievementDiaries()
        give("coins", 130_000)
        free(COUNCIL.size, COMPLETE)
        server("diary task open") { assertEquals(false, diaries.isDone(it, DiaryTask.LumbBarrowsGloves)) }
        use("Buy-items")
        server("the full stock", keepModal = true) { assertEquals(expected, stock(it)) }
        steps += PlaythroughStep.BuyFromShop(BARROWS, 1)
        expectCarrying(BARROWS)
        expectNotCarrying("coins")
        server("diary task done") { assertEquals(true, diaries.isDone(it, DiaryTask.LumbBarrowsGloves)) }
    }

    /** "All items in the Chest are discounted by 20%": 104,000, not 130,000. */
    @Test
    fun GameTestState.`the elite lumbridge diary takes a fifth off`() = chest {
        give("coins", 104_000)
        free(COUNCIL.size, COMPLETE)
        server("the Elite tier done") {
            for (task in DiaryTask.of(DiaryRegion.Lumbridge, DiaryTier.Elite)) AchievementDiaries().complete(it, task)
        }
        use("Buy-items")
        steps += PlaythroughStep.BuyFromShop(BARROWS, 1)
        expectCarrying(BARROWS)
        expectNotCarrying("coins")
    }

    /** Wiki: gloves "buy N/A"; a kitchen weapon sells back at 40% (at 2% less per one in stock). */
    @Test
    fun GameTestState.`gloves can't be sold back and a weapon sells for less than it costs`() = chest {
        free(COUNCIL.size, COMPLETE)
        give(DRAGON)
        give(CLEAVER)
        use("Buy-items")
        server("buys low, sells high", keepModal = true) {
            val shop = checkNotNull(it.openedShop) { "no shop open" }
            assertEquals(40.0 to 130.0, shop.buyPercentage to shop.sellPercentage)
        }
        ifButton("shopside:items", sub = 0, op = SELL_ONE, obj = DRAGON)
        expectCarrying(DRAGON)
        expectNotCarrying("coins")
        use("Buy-items")
        ifButton("shopside:items", sub = 1, op = SELL_ONE, obj = CLEAVER)
        expectNotCarrying(CLEAVER)
        server("paid in coins") { check(it.inv.count(objs.coins) > 0) { "the cleaver sold for nothing" } }
    }

    /** The generic bank scripts serve the other two ops, from the chest's first stage on. */
    @Test
    fun GameTestState.`the chest is a bank with a collection box`() = chest {
        free(0)
        use("Bank")
        server("the bank is open", keepModal = true) { check(it.ui.containsModal(interfaces.bank_main)) { "no bank" } }
        use("Collect")
        server("the collection box is open", keepModal = true) {
            check(it.ui.containsModal(interfaces.ge_collection_box)) { "no collection box" }
        }
    }

    private fun GameTestState.chest(steps: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT,
                CooksAssistant::class,
                CulinaromancersChest::class,
                GenericShopsScript::class,
                ShopScript::class,
                BankBooth::class,
                GrandExchangeScript::class,
            ) {
                standAt(BESIDE, teleport = true)
                steps()
            }
        )

    private fun PlaythroughBuilder.use(op: String) = locOp(CHEST, op, near = AT, radius = 1)

    /** The first [members] of the council at their end states, the rest still frozen. */
    private fun PlaythroughBuilder.free(members: Int, main: Int = FROZEN) {
        setVarbit(MAIN, main)
        for ((varbit, end) in COUNCIL.take(members)) setVarbit(varbit, end)
    }

    private fun GameTestState.objId(name: String): Int =
        cacheTypes.objs.values.first { it.internalName == name }.id

    /** The first [tiers] gloves and weapons at the Wiki's stock counts. */
    private fun GameTestState.itemStock(tiers: Int, gloves: Int, weapons: Int): Map<Int, Int> =
        (1..tiers).associate { objId("hundred_gauntlets_level_$it") to gloves } +
            WEAPONS.take(tiers).associate { objId(it) to weapons }

    /** The open shop's stock: obj id to count. */
    private fun stock(player: Player): Map<Int, Int> =
        checkNotNull(player.openedShop) { "no shop open" }.inv.filterNotNull().associate { it.id to it.count }

    private companion object {
        const val CHEST = "hundred_goodchest_base"
        const val MAIN = "hundred_main_quest_var"
        const val FROZEN = 3
        const val FINAL_FIGHT = 4
        const val COMPLETE = 5
        const val SELL_ONE = 2
        const val DRAGON = "hundred_gauntlets_level_9"
        const val BARROWS = "hundred_gauntlets_level_10"
        const val CLEAVER = "hundred_cleaver"

        /** Wiki map pin, and the tile south of it. */
        val AT = CoordGrid(3219, 9623, 0)
        val BESIDE = CoordGrid(3219, 9622, 0)

        /** The subquests' end states (quest_end_states.tsv). */
        val COUNCIL =
            listOf(
                "hundred_dwarf_quest" to 60,
                "100goblin" to 40,
                "100_pirate_quest_var" to 110,
                "100guide_prog" to 5,
                "hundred_dave_main" to 5,
                "100_ogre_prog" to 170,
                "chickenquest" to 20,
                "hundred_ilm_quest" to 50,
            )

        /** Wiki "0 Subquests" .. "8 Subquests": the cheese row. */
        val CHEESE = listOf(1, 2, 3, 4, 5, 10, 13, 15, 18)

        val WEAPONS =
            listOf(
                "hundred_spoon",
                "hundred_whisk",
                "hundred_spork",
                "hundred_spatula",
                "hundred_frying_pan",
                "hundred_skewer",
                "hundred_rollingpin",
                "hundred_knife",
                "hundred_hammer",
                CLEAVER,
            )
    }
}
