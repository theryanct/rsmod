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

    /** Backlog #41: the star shop's soft clay pack had no Open. Wiki "Dusuri's Star Shop". */
    @Test
    fun GameTestState.`a star shop soft clay pack opens into 100 noted soft clay`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, ItemPacks::class) {
                give("star_pack_softclay")
                heldOp("star_pack_softclay", "Open")
                expectCarrying("cert_softclay", 100)
            }
        )

    /**
     * manual_shops.tsv `alias`: the Falador shop assistant trades with the Falador General Store.
     */
    @Test
    fun GameTestState.`the falador shop assistant's trade opens the general store`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, GenericShopsScript::class) {
                npcOp("generalassistant4", "Trade", at = FALADOR_ASSISTANT, expectDialogue = false)
                server("the general store is open") {
                    check(it.openedShop != null) { "Trade opened no shop" }
                }
            }
        )

    /** manual_shops.tsv generated store: Brikka (Deepfin Point) sells her Wiki drinks. */
    @Test
    fun GameTestState.`brikka's trade opens her shop`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, GenericShopsScript::class) {
                npcOp("deepfin_dwarf_brikka", "Trade", at = BRIKKA, expectDialogue = false)
                server("Brikka's shop is open") {
                    check(it.openedShop != null) { "Trade opened no shop" }
                }
            }
        )

    private companion object {
        /** world-spawns 0_46_52_14_60. */
        val FALADOR_ASSISTANT = CoordGrid(2958, 3388, 0)
        /** world-spawns 0_30_43_20_8. */
        val BRIKKA = CoordGrid(1940, 2760, 0)
        /** Dreven, by the Champions' Guild bush patch (world-spawns 0_49_52_47_28). */
        val DREVEN = CoordGrid(3183, 3356, 0)
    }
}
