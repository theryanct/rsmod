package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.goblindiplomacy.GoblinDiplomacy
import org.rsmod.content.quests.goblindiplomacy.GoblinDiplomacy.Companion.GOBLIN_DIPLOMACY

/**
 * Goblin Diplomacy, from the Quick guide's armour steps. Regression (Ryan 2026-11-28): Talk-to on
 * the generals during the quest replayed a "Dialogue 1..5" menu and never took the armour; the
 * runner now plays one random argument and Talk-to while carrying the stage's armour shows it.
 *
 * The opening chat is a random variant, so the start is forced; the armour steps are exact.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GoblinDiplomacyPlaythroughTest {
    @Test
    fun GameTestState.`goblin diplomacy armour by talk-to`() =
        runPlaythrough(
            playthrough(GOBLIN_DIPLOMACY, GoblinDiplomacy::class) {
                val bentnoze = coords("0_46_54_15_57")
                forceState(3)
                // Quick guide: orange armour first, then dark blue, then plain (brown) armour.
                give("goblin_armour_orange")
                talk("general_bentnoze_red", at = bentnoze)
                expectState(4)
                expectNotCarrying("goblin_armour_orange")
                give("goblin_armour_darkblue")
                talk("general_bentnoze_red")
                expectState(5)
                give("goblin_armour")
                talk("general_bentnoze_red")
                expectComplete()
                expectCarrying("gold_bar")
            }
        )
}
