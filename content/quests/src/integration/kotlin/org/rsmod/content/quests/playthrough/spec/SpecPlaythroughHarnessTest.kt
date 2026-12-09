package org.rsmod.content.quests.playthrough.spec

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.impcatcher.ImpCatcher
import org.rsmod.content.quests.impcatcher.ImpCatcher.Companion.IMP_CATCHER
import org.rsmod.map.CoordGrid

/** The shared spec harness ([runSpecPlaythrough]) on the first spec'd quest, Imp Catcher. */
@Execution(ExecutionMode.SAME_THREAD)
class SpecPlaythroughHarnessTest {
    @Test
    fun `reads the spec's test table`() {
        val spec = SpecPlaythrough.test("imp_catcher")
        assertEquals(CoordGrid(3103, 3163, 2), spec.start)
        assertEquals(CoordGrid(3103, 3163, 2), spec.npcAt("wizard_mizgog_quest"))
        val built = specPlaythrough("imp_catcher", IMP_CATCHER, ImpCatcher::class) {}
        for (default in SpecPlaythrough.DEFAULT_SCRIPTS) assertTrue(default in built.scripts, "missing $default")
    }

    @Test
    fun GameTestState.`imp catcher spec playthrough`() =
        runSpecPlaythrough("imp_catcher", IMP_CATCHER, ImpCatcher::class) { spec ->
            // Quick guide 1: Wizard Mizgog, top floor of the Wizards' Tower.
            talk(
                "wizard_mizgog",
                at = spec.npcAt("wizard_mizgog_quest"),
                options = listOf("Give me a quest please.", "Yes."),
            )
            expectState(1)
            // Quick guide 2: the four beads (dropped by imps).
            for (bead in listOf("red_bead", "yellow_bead", "black_bead", "white_bead")) give(bead)
            // Quick guide 3: hand them in.
            talk("wizard_mizgog")
            expectComplete()
            expectCarrying("amulet_of_accuracy")
        }
}
