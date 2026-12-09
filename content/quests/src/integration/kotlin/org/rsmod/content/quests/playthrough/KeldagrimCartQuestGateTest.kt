package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.fishingcontest.FishingContest.Companion.FISHING_CONTEST
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.giantdwarf.KeldagrimCarts
import org.rsmod.map.CoordGrid

/**
 * Quest unlock gate on the White Wolf Mountain minecart (Fishing Contest; Ryan 12-08: every quest
 * unlock is locked until the quest is done; unlock_probes.py listed it as never refused in a test).
 * The route is gated where the ticket is sold: the White Wolf Mountain conductor won't sell one
 * before Fishing Contest (authored line), and sells one after.
 */
@Execution(ExecutionMode.SAME_THREAD)
class KeldagrimCartQuestGateTest {
    @Test
    fun GameTestState.`the white wolf mountain conductor sells tickets only after fishing contest`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, KeldagrimCarts::class) {
                server("The Giant Dwarf started") { p ->
                    p.setQuestState(BuiltQuests.all.first { it.name == "The Giant Dwarf" }, GIANT_DWARF_STARTED)
                }
                give("coins", 1000)
                npcOp(CONDUCTOR, "Tickets", at = CONDUCTOR_AT, expectDialogue = true)
                expectHeard("I can't take you to Keldagrim yet.")
                expectNotCarrying(TICKET)

                completeOtherQuest(FISHING_CONTEST)
                npcOp(CONDUCTOR, "Tickets", at = CONDUCTOR_AT, options = listOf("Keldagrim (100 coins)"), expectDialogue = true)
                expectCarrying(TICKET)
            }
        )

    private companion object {
        const val CONDUCTOR = "dwarf_city_train_conductor6"
        const val TICKET = "dwarf_minecart_ticket_whitewolf_kelda"
        /** GdStages.STARTED (internal to main). */
        const val GIANT_DWARF_STARTED = 10
        /** npcs_members_infobox.toml 0_44_154_59_17. */
        val CONDUCTOR_AT = CoordGrid(2875, 9873, 0)
    }
}
