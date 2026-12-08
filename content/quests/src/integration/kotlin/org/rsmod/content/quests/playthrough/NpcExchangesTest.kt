package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.npcs.exchanges.NpcExchanges

/**
 * The trade sweep's last "no Wiki store" Trades are exchanges (NpcExchanges): Wizard Jalarast's
 * splitbark armour, Amrod's crystal shards, the Fossil Collector's numulites.
 */
@Execution(ExecutionMode.SAME_THREAD)
class NpcExchangesTest {
    @Test
    fun GameTestState.`jalarast makes splitbark boots from bark, fine cloth and 1,000 coins`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, NpcExchanges::class) {
                give("hollow_bark")
                give("fine_cloth")
                give("coins", 1500)
                npcOp("armourmaking_wizard", "Trade", options = listOf("Buy Boots"), at = JALARAST)
                expectCarrying("splitbark_greaves")
                expectCarrying("coins", 500)
                expectNotCarrying("hollow_bark")
                expectNotCarrying("fine_cloth")
            }
        )

    @Test
    fun GameTestState.`amrod gives 250 crystal shards for an armour seed`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, NpcExchanges::class) {
                give("prif_armour_seed")
                npcOp("prif_citizen_amrod", "Trade", at = AMROD)
                expectNotCarrying("prif_armour_seed")
                expectCarrying("prif_crystal_shard", 250)
            }
        )

    @Test
    fun GameTestState.`the fossil collector gives 100 numulites a small fossil`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, NpcExchanges::class) {
                give("fossil_small_unid", 3)
                npcOp("fossil_shopkeeper", "Trade", options = listOf("#3", "Goodbye."), at = MARY)
                expectNotCarrying("fossil_small_unid")
                expectCarrying("fossil_numulite", 300)
            }
        )

    private companion object {
        val JALARAST = coords("1_48_49_34_27")
        val AMROD = coords("0_50_95_38_46")
        val MARY = coords("0_58_59_27_29")
    }
}
