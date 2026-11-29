package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.enlightenedjourney.EnlightenedJourney
import org.rsmod.content.quests.enlightenedjourney.EnlightenedJourney.Companion.ENLIGHTENED_JOURNEY

/**
 * Enlightened Journey's origami-stage menus (Wiki transcript): "Talking to Auguste after losing
 * the required materials" and "Giving Auguste a dyed origami balloon" answer both options with
 * `above`: the how-to, or what is still needed.
 *
 * Its own class, not EnlightenedJourneyPlaythroughTest: InterruptionTest sweeps every enabled test
 * there, and these assert the text of one uninterrupted chat.
 */
@Execution(ExecutionMode.SAME_THREAD)
class EnlightenedJourneyBranchesTest {
    @Test
    fun GameTestState.`auguste after losing the materials`() =
        runPlaythrough(
            playthrough(ENLIGHTENED_JOURNEY, EnlightenedJourney::class) {
                forceState(EnlightenedJourney.ORIGAMI)
                talk("zep_piccard", at = AUGUSTE, options = listOf(HOW))
                expectHeard(HOW_TO)
                talk("zep_piccard", options = listOf(LOST))
                expectHeard("You don't seem to have any of the materials.")
                expectNotHeard(HOW_TO)
            }
        )

    @Test
    fun GameTestState.`auguste given a dyed balloon`() =
        runPlaythrough(
            playthrough(ENLIGHTENED_JOURNEY, EnlightenedJourney::class) {
                forceState(EnlightenedJourney.ORIGAMI)
                give("zep_toy_balloon_blue")
                talk("zep_piccard", at = AUGUSTE, options = listOf(HOW))
                expectHeard("The dye could contaminate the experiment.")
                expectHeard(HOW_TO)
                give("papyrus", 3)
                talk("zep_piccard", options = listOf(LOST))
                expectHeard("You need a ball of wool, an unlit candle, and a full sack of potatoes.")
                expectState(EnlightenedJourney.ORIGAMI)
            }
        )

    private companion object {
        val AUGUSTE = coords("0_43_52_58_28")

        const val HOW = "How do you make the origami balloon?"
        const val LOST = "I lost some items, what do I need again?"
        const val HOW_TO = "First, use the papyrus on the ball of wool."
    }
}
