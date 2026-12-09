package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.impcatcher.ImpCatcher
import org.rsmod.content.quests.impcatcher.ImpCatcher.Companion.IMP_CATCHER

/** [PlaythroughBuilder.timedRun]: no auto-relog inside a timed run; outside it the relog still runs. */
@Execution(ExecutionMode.SAME_THREAD)
class TimedRunTest {
    @Test
    fun GameTestState.`a state change inside a timed run is not auto-relogged`() {
        PlaythroughMode.lines.clear()
        runPlaythrough(
            playthrough(IMP_CATCHER, ImpCatcher::class) {
                timedRun("proof: a round a logout would end") {
                    talk("wizard_mizgog_quest", options = listOf("Give me a quest please.", "Yes."))
                    expectState(1)
                }
            }
        )
        val lines = PlaythroughMode.lines
        assertTrue(lines.any { "skipped at state 1 (timed run: proof" in it }, lines.joinToString("\n"))
        assertTrue(lines.none { "auto-relog" in it && "state 1" in it && "skipped" !in it }, lines.joinToString("\n"))
    }

    @Test
    fun GameTestState.`the same change outside a timed run is auto-relogged`() {
        PlaythroughMode.lines.clear()
        runPlaythrough(
            playthrough(IMP_CATCHER, ImpCatcher::class) {
                talk("wizard_mizgog_quest", options = listOf("Give me a quest please.", "Yes."))
                expectState(1)
            }
        )
        val lines = PlaythroughMode.lines
        assertTrue(lines.any { "auto-relog" in it && "state 1" in it && "skipped" !in it }, lines.joinToString("\n"))
    }
}
