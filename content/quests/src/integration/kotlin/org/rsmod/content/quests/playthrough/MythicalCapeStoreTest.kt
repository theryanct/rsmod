package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.shops.ShopScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.shops.GenericShopsScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT

/**
 * Jack's Mythical Cape Store (Myths' Guild, top floor) sells the mythical cape for 10,000 coins (Wiki "Mythical cape":
 * "can be purchased from Jack ... for 10,000 coins"; its store's StoreTableHead sets no sellmultiplier, the Wiki's
 * default 100%). It was 13,000: the shop generator's own default of 130% (tools/shops wiki_shops_to_tsv.py
 * SELL_OVERRIDES puts the Wiki's back for this store). The player holds exactly 10,000 coins: one cape bought, none left.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MythicalCapeStoreTest {
    @Test
    fun GameTestState.`jack sells the mythical cape for 10,000 coins`() {
        val cape = objId(CAPE)
        val coins = objId(COINS)
        runPlaythrough(
            // ShopScript handles the shop's buttons: without it the Buy click had no handler (cape probe 52150513493).
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, GenericShopsScript::class, ShopScript::class) {
                give(COINS, PRICE)
                buyFrom(JACK_NPC, CAPE, at = JACK)
                server("one cape for 10,000 coins") { player ->
                    val capes = player.inv.count { it?.id == cape }
                    val left = player.inv.filterNotNull().filter { it.id == coins }.sumOf { it.count }
                    check(capes == 1) { "bought $capes capes" }
                    check(left == 0) { "$left coins left of $PRICE: the cape cost ${PRICE - left}" }
                }
            }
        )
    }

    private fun GameTestState.objId(name: String): Int = cacheTypes.objs.values.first { it.internalName == name }.id

    private companion object {
        const val CAPE = "mythical_cape"
        const val COINS = "coins"
        /** Wiki "Mythical cape" (and its Infobox value). */
        const val PRICE = 10_000
        const val JACK_NPC = "myths_guild_cape_seller"
        /** His spawn (generic-shops npcs.toml). */
        val JACK = coords("2_38_44_19_31")
    }
}
