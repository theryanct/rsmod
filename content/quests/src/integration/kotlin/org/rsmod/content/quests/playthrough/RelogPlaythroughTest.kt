package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT

/**
 * Interruption tests: the player logs out mid-quest (`relog()`: saved to a real SQLite db through
 * the production save pipelines, then loaded into a fresh player through the production load
 * pipelines and appliers) and the playthrough continues on the reloaded player.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RelogPlaythroughTest {
    @Test
    fun GameTestState.`cooks assistant survives a relog mid-quest`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                val cook = coords("0_50_50_8_15")
                talk(
                    "cook",
                    at = cook,
                    options =
                        listOf(
                            "What's wrong?",
                            "Yes.",
                            "Actually, I know where to find this stuff.",
                        ),
                )
                expectState(1)
                // Two of the three ingredients gathered, and a level, before logging out.
                give("egg")
                give("bucket_milk")
                setLevel("cooking", 10)
                relog()
                expectState(1)
                expectCarrying("egg")
                expectCarrying("bucket_milk")
                expectNear(cook, radius = 3)
                // Back in: gather the last one and hand everything in.
                give("pot_flour")
                talk("cook")
                expectComplete()
                // The completed quest is still complete after another relog.
                relog()
                expectComplete()
                expectNotCarrying("egg")
            }
        )
}
