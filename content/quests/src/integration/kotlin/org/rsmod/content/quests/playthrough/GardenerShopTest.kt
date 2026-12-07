package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.shops.GenericShopsScript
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
                server("Farming Supplies is open") { check(it.openedShop != null) { "Trade opened no shop" } }
            }
        )

    private companion object {
        /** Dreven, by the Champions' Guild bush patch (world-spawns 0_49_52_47_28). */
        val DREVEN = CoordGrid(3183, 3356, 0)
    }
}
