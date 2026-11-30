package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.shops.GenericShopsScript
import org.rsmod.content.quests.daddyshome.DaddysHome
import org.rsmod.content.quests.daddyshome.DaddysHome.Companion.DADDYS_HOME
import org.rsmod.content.skills.construction.Sawmill
import org.rsmod.map.CoordGrid

/**
 * Ryan, live: the Varrock Sawmill operator (behind his hut counter at 3302,3492) said "I can't
 * reach that!" for Trade while Buy-plank and Talk-to worked across the counter (they had ap
 * binds; Trade had no handler at all). He is flagged across the barrier (npc_barriers.tsv), so
 * EVERY op runs its own handler from the counter tile 3302,3491: the runner copies the real
 * counter walls between the two tiles (`from`).
 */
@Execution(ExecutionMode.SAME_THREAD)
class SawmillCounterTest {
    @Test
    fun GameTestState.`sawmill operator talk-to buy-plank and trade work across the counter`() =
        runPlaythrough(
            playthrough(DADDYS_HOME, DaddysHome::class, Sawmill::class, GenericShopsScript::class) {
                // Buy-plank: one log and the 100 coin fee make one plank (no menu for one kind).
                give("logs")
                give("coins", 100)
                npcOp("poh_sawmill_opp", "Buy-plank", at = SAWMILL, from = COUNTER, expectDialogue = false)
                expectCarrying("woodplank")
                expectNotCarrying("logs")
                expectNotCarrying("coins")
                // Trade: the Construction supplies shop (Wiki: saw, bolt of cloth, nails).
                npcOp("poh_sawmill_opp", "Trade", at = SAWMILL, from = COUNTER, expectDialogue = false)
                server("the Construction supplies shop is open") { player ->
                    check(player.openedShop != null) { "Trade opened no shop" }
                }
                // Talk-to: his own conversation (no quest wants him yet).
                talk("poh_sawmill_opp", at = SAWMILL, from = COUNTER, options = listOf("No thanks."))
                expectHeard("Do you want me to make some planks for you?")
            }
        )

    private companion object {
        /** The Lumber Yard's sawmill operator (3302,3492) and the tile across his counter. */
        val SAWMILL = coords("0_51_54_38_36")
        val COUNTER = CoordGrid(3302, 3491, 0)
    }
}
