package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.DialogueVariants
import org.rsmod.content.quests.goblindiplomacy.GoblinDiplomacy
import org.rsmod.content.quests.goblindiplomacy.GoblinDiplomacy.Companion.GOBLIN_DIPLOMACY
import org.rsmod.map.CoordGrid

/**
 * Goblin Diplomacy, from the Quick guide's armour steps. Regression (Ryan 2026-11-28): Talk-to on
 * the generals during the quest replayed a "Dialogue 1..5" menu and never took the armour; the
 * runner now plays one random argument and Talk-to while carrying the stage's armour shows it.
 *
 * From state 0: the opening chat is a random argument, so the test plays the first variant
 * ([DialogueVariants]) through "What about a different colour?" -> "Yes."; the armour steps are exact.
 * The final plain goblin mail is searched out of the Goblin Village crate, as in OSRS.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GoblinDiplomacyPlaythroughTest {
    @Test
    fun GameTestState.`goblin diplomacy armour by talk-to`() =
        runPlaythrough(
            playthrough(GOBLIN_DIPLOMACY, GoblinDiplomacy::class) {
                val bentnoze = coords("0_46_54_15_57")
                // The opening chat is a random argument: play "Dialogue 1" (the Wiki's first).
                server("first argument variant") { DialogueVariants.fixed = 0 }
                talk(
                    "general_bentnoze_red",
                    at = bentnoze,
                    options =
                        listOf(
                            "Yes, he looks fat.",
                            "Why are you arguing about the colour of your armour?",
                            "Do you want me to pick an armour colour for you?",
                            "What about a different colour?",
                            "Yes.",
                            "Okay, I'll be back soon.",
                        ),
                )
                server("random variants again") { DialogueVariants.fixed = null }
                expectState(3)
                // Quick guide: orange armour first, then dark blue, then plain (brown) armour.
                give("goblin_armour_orange")
                talk("general_bentnoze_red", at = bentnoze)
                expectState(4)
                expectNotCarrying("goblin_armour_orange")
                give("goblin_armour_darkblue")
                talk("general_bentnoze_red")
                expectState(5)
                // The plain goblin mail is earned: Search the crate north of the generals' hut
                // (Quest Helper searchBehindGenerals, goblin_outpost_large_crate_armour1 at
                // 2959,3514,0 in qh_steps.tsv / qh_loc_sites.tsv).
                locOp("goblin_outpost_large_crate_armour1", "Search", near = GENERALS_CRATE, radius = 1, expectDialogue = true)
                expectCarrying("goblin_armour")
                talk("general_bentnoze_red")
                expectComplete()
                expectCarrying("gold_bar")
            }
        )

    private companion object {
        /** Quest Helper's goblin_outpost_large_crate_armour1 (qh_loc_sites.tsv: 2959,3514,0). */
        val GENERALS_CRATE = CoordGrid(2959, 3514, 0)
    }
}
