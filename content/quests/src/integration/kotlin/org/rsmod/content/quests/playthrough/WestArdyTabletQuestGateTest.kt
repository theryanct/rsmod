package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.biohazard.Biohazard.Companion.BIOHAZARD
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.construction.ArceuusLectern
import org.rsmod.map.CoordGrid

/**
 * Quest unlock gate on the West Ardougne teleport tablet at the Arceuus lectern (Biohazard; Ryan
 * 12-08: every quest unlock locked until the quest is done; checklist-unlocks-batch3 1b). Before
 * Biohazard the lectern refuses it (authored line) and uses no essence block; after, it makes one.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WestArdyTabletQuestGateTest {
    @Test
    fun GameTestState.`the west ardougne tablet needs biohazard`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, ArceuusLectern::class) {
                setVarbit("spellbook", ARCEUUS)
                setLevel("magic", 99)
                give("arceuus_essence_block_dark", 2)
                for (rune in RUNES) give(rune, 50)
                standAt(LECTERN.translateZ(-1), teleport = true)

                locOp("arceuus_lectern", "Study", near = LECTERN, radius = 2, expectDialogue = true, options = listOf("West ardougne teleport", "#1"))
                expectMessage("You need to complete Biohazard to make that tablet.")
                expectNotCarrying("teletab_westardy")
                expectCarrying("arceuus_essence_block_dark", 2)

                completeOtherQuest(BIOHAZARD)
                locOp("arceuus_lectern", "Study", near = LECTERN, radius = 2, expectDialogue = true, options = listOf("West ardougne teleport", "#1"))
                idle(6)
                expectCarrying("teletab_westardy")
            }
        )

    private companion object {
        /** Spellbook.Arceuus.varValue. */
        const val ARCEUUS = 3
        /** maplocs.py: arceuus_lectern (1679,3765) in the Arceuus library. */
        val LECTERN = CoordGrid(1679, 3765, 0)
        val RUNES = listOf("lawrune", "soulrune", "bloodrune", "earthrune", "waterrune", "firerune", "airrune", "deathrune")
    }
}
