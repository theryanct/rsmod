package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.learningtheropes.LearningTheRopes
import org.rsmod.content.quests.learningtheropes.LearningTheRopes.Companion.LEARNING_THE_ROPES
import org.rsmod.game.entity.player.SessionStateEvent
import org.rsmod.map.CoordGrid

/**
 * Learning the Ropes (the Tutorial Island quest). This server has no Tutorial Island: everyone
 * starts on the mainland, and [LearningTheRopes] marks the quest done (the `tutorial` varp at its
 * end state 671) on login off the island. A player on the island is never touched.
 *
 * TODO: the Wiki's tutorial itself (Gielinor Guide, Survival Expert, ... Magic Instructor) isn't
 * built, so it can't be played step by step; these tests cover the login completion instead.
 * There is no hand-in, so no close-at-hand-in test.
 *
 * A mid-run login on the mainland is published from a `server` step (the event a real login
 * sends): a [relog] there would change the Perm `tutorial` varp on load, which the relog check
 * reports as lost.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class LearningTheRopesPlaythroughTest {
    @Test
    fun GameTestState.`learning the ropes playthrough`() {
        lateinit var scope: GameTestScope
        runPlaythrough(
            playthrough(LEARNING_THE_ROPES, LearningTheRopes::class) {
                // The test player logged in at 3200,3200 (the mainland) with the script loaded.
                expectComplete()
                // A fresh account (forced: there is no island to start it on) logging in on the
                // mainland gets the quest.
                forceState(0)
                standAt(LUMBRIDGE)
                server("log in on the mainland") { scope.eventBus.publish(SessionStateEvent.Login(it)) }
                expectComplete()
                // Logging in again leaves a finished tutorial alone.
                relog()
                expectComplete()
            }
        ) {
            scope = this
        }
    }

    /**
     * The "requirement": only players off Tutorial Island are completed. An unfinished tutorial
     * (forced: the island's steps aren't built) logging in on the island keeps its progress; a value
     * past the end state is left alone.
     */
    @Test
    fun GameTestState.`learning the ropes requirements`() {
        lateinit var scope: GameTestScope
        runPlaythrough(
            playthrough(LEARNING_THE_ROPES, LearningTheRopes::class) {
                forceState(TUTORIAL_MIDWAY)
                standAt(TUTORIAL_ISLAND)
                relog()
                expectState(TUTORIAL_MIDWAY)
                server("log in on Tutorial Island") { scope.eventBus.publish(SessionStateEvent.Login(it)) }
                expectState(TUTORIAL_MIDWAY)
                standAt(LUMBRIDGE)
                server("log in on the mainland") { scope.eventBus.publish(SessionStateEvent.Login(it)) }
                expectComplete()
                expectState(LearningTheRopes.COMPLETE)
                forceState(PAST_END)
                server("log in again") { scope.eventBus.publish(SessionStateEvent.Login(it)) }
                expectState(PAST_END)
            }
        ) {
            scope = this
        }
    }

    private companion object {
        /** Lumbridge Castle courtyard (the mainland start). */
        val LUMBRIDGE = CoordGrid(3222, 3218, 0)
        /** Tutorial Island, by the Survival Expert (Wiki map). */
        val TUTORIAL_ISLAND = CoordGrid(3103, 3095, 0)
        /** A `tutorial` varp value part-way through the island (any value below 671). */
        const val TUTORIAL_MIDWAY = 120
        const val PAST_END = 1000
    }
}
