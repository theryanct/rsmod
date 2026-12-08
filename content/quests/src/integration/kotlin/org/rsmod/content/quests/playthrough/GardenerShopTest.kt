package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.shops.GenericShopsScript
import org.rsmod.content.generic.shops.ItemPacks
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.map.CoordGrid

/**
 * Ryan's find (2026-12-07): Dreven's Trade did nothing. Every gardener's Trade opens the Wiki's
 * "Farming Supplies" store (generic-shops manual_shops.tsv, cache inv farmer_supplies).
 */
@Execution(ExecutionMode.SAME_THREAD)
class GardenerShopTest {
    @Test
    fun GameTestState.`dreven's trade opens farming supplies`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, GenericShopsScript::class) {
                npcOp("farming_gardener_bush_1", "Trade", at = DREVEN, expectDialogue = false)
                server("Farming Supplies is open") {
                    check(it.openedShop != null) { "Trade opened no shop" }
                }
            }
        )

    /** Ryan's find (2026-12-07): shop packs' Open did nothing. Wiki "Item pack": 100, noted. */
    @Test
    fun GameTestState.`an empty bucket pack opens into 100 noted buckets`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, ItemPacks::class) {
                give("pack_bucket")
                heldOp("pack_bucket", "Open")
                expectCarrying("cert_bucket_empty", 100)
            }
        )

    private companion object {
        /** Dreven, by the Champions' Guild bush patch (world-spawns 0_49_52_47_28). */
        val DREVEN = CoordGrid(3183, 3356, 0)
    }
}
