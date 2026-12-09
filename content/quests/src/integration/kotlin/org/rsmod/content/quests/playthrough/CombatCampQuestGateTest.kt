package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.ArdougneEasyScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.biohazard.Biohazard.Companion.BIOHAZARD
import org.rsmod.map.CoordGrid

/**
 * Quest unlock gate on the Combat Training Camp (Biohazard; Ryan 12-08: every quest unlock locked
 * until the quest is done; checklist-unlocks-batch3 1c). Before Biohazard the camp gate refuses
 * (authored line) and the player stays outside; after, it lets the player through.
 */
@Execution(ExecutionMode.SAME_THREAD)
class CombatCampQuestGateTest {
    @Test
    fun GameTestState.`the combat training camp needs biohazard`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, ArdougneEasyScript::class) {
                standAt(OUTSIDE, teleport = true)
                locOp("lathastraining_gatel", "Open", near = GATE, radius = 2, from = OUTSIDE)
                expectMessage("The camp is only open to those who have helped King Lathas.")
                // CI 48397188521: the approach can end on the gate's own tile (z 3356): still outside.
                server("still outside the camp") { check(it.coords.z <= GATE.z) { "inside before Biohazard: ${it.coords}" } }

                completeOtherQuest(BIOHAZARD)
                locOp("lathastraining_gatel", "Open", near = GATE, radius = 2, from = OUTSIDE)
                server("inside the camp") { check(it.coords.z > GATE.z) { "not let in after Biohazard: ${it.coords}" } }
            }
        )

    private companion object {
        /** maplocs.py: lathastraining_gatel (2517,3356), gater (2518,3356); the camp is north. */
        val GATE = CoordGrid(2517, 3356, 0)
        val OUTSIDE = CoordGrid(2517, 3355, 0)
    }
}
