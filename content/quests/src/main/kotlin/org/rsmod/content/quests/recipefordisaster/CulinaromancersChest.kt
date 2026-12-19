package org.rsmod.content.quests.recipefordisaster

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.shops.Shops
import org.rsmod.api.type.refs.inv.InvReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.game.entity.Player
import org.rsmod.game.type.inv.InvType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Culinaromancer's Chest in the Lumbridge Castle cellar (OSRS Wiki "Culinaromancer's Chest").
 * The cache shows it from main var 3 (the council frozen). Its Bank and Collect ops are the generic
 * ones every bank loc gets; Buy-food and Buy-items open the stock the player has earned: one step
 * per council member freed, and the full one (Barrows gloves) only with the whole quest complete.
 *
 * The stocks are the cache invs `hundred_foodchest1..10` / `hundred_rewardchest1..10`, filled from
 * the Wiki's tables in generic-shops' manual_shops.tsv. Prices: sells at 130% (104% with the Elite
 * Lumbridge & Draynor Diary: "discounted by 20%"), buys at 40%, 2% per item of stock.
 */
class CulinaromancersChest
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val shops: Shops,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onLocOpLabel(locTypes, ChestLocs.chest, "Buy-food") { open(ChestInvs.food) }
        onLocOpLabel(locTypes, ChestLocs.chest, "Buy-items") { open(ChestInvs.items) }
    }

    private fun ProtectedAccess.open(stocks: List<InvType>) {
        val discount = diaries.tierComplete(player, DiaryRegion.Lumbridge, DiaryTier.Elite)
        shops.open(
            player = player,
            title = "Culinaromancer's Chest",
            shopInv = stocks[stage(player)],
            buyPercentage = 40.0,
            sellPercentage = if (discount) 104.0 else 130.0,
            changePercentage = 2.0,
        )
    }

    internal companion object {
        private const val COUNCIL = 8
        private const val QUEST_COMPLETE = 5

        /** 0..8 council members freed, 9 the quest complete (an index into the ten stocks). */
        fun stage(player: Player): Int =
            if (player.vars[RfdVarBits.main] >= QUEST_COMPLETE) COUNCIL + 1
            else COUNCIL - councilLeft(player)
    }
}

internal object ChestLocs : LocReferences() {
    /** `hundred_goodchest`'s shown form (main var 3-5). */
    val chest = find("hundred_goodchest_base")
}

internal object ChestInvs : InvReferences() {
    val food: List<InvType> = (1..10).map { find("hundred_foodchest$it") }
    val items: List<InvType> = (1..10).map { find("hundred_rewardchest$it") }
}
