package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.eaglespeak.EaglesPeak
import org.rsmod.content.quests.eaglespeak.EaglesPeak.Companion.EAGLES_PEAK
import org.rsmod.map.CoordGrid

/**
 * Quest unlock gate on the giant eagle transport (Eagles' Peak; Ryan 12-08: every quest unlock locked
 * until the quest is done; checklist-unlocks-batch3 6). The gate is the quest's end state
 * (EaglesPeak.COMPLETE 40): one step short, Quick-travel gives the Wiki box and the player stays at
 * the peak; complete, the eagle flies to the polar eyrie.
 */
@Execution(ExecutionMode.SAME_THREAD)
class EagleTransportQuestGateTest {
    @Test
    fun GameTestState.`the giant eagles need eagles' peak complete`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, EaglesPeak::class) {
                give("rope")
                setOtherQuestState(EAGLES_PEAK, EaglesPeak.COMPLETE - 1)
                npcOp("eaglepeak_eagle_polar", "Quick-travel", at = PEAK_POLAR_EAGLE, expectDialogue = true)
                expectHeard("You must have completed the Eagles' Peak quest before you can try to lasso a giant eagle.")
                expectNear(PEAK_POLAR_EAGLE, radius = 3)

                setOtherQuestState(EAGLES_PEAK, EaglesPeak.COMPLETE)
                npcOp("eaglepeak_eagle_polar", "Quick-travel", at = PEAK_POLAR_EAGLE, expectDialogue = false)
                idle(4)
                expectNear(POLAR_EYRIE_LANDING, radius = 3)
            }
        )

    private companion object {
        /** FremennikDiaryMediumTest: the polar eagle at the peak (3_31_77_42_35) and its landing. */
        val PEAK_POLAR_EAGLE = CoordGrid(2026, 4963, 3)
        val POLAR_EYRIE_LANDING = CoordGrid(2726, 10215, 0)
    }
}
