package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.ernest.ErnestTheChicken
import org.rsmod.content.quests.ernest.ErnestTheChicken.Companion.ERNEST
import org.rsmod.map.CoordGrid

/**
 * Proof test for the always-on playthrough trace (Ryan 2026-12-09): a deliberately wrong loc step
 * must fail with a TRACE block naming the script that claimed the op (Ernest the Chicken's compost
 * heap "Search" handler), plus the tile, quest state, messages, options and inventory lines.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PlaythroughTraceTest {
    @Test
    fun GameTestState.`a failed locOp prints the claiming handler`() {
        val failure =
            assertThrows<Throwable> {
                runPlaythrough(
                    playthrough(ERNEST, ErnestTheChicken::class) {
                        // Wrong on purpose: no such menu option after searching the heap.
                        locOp(
                            "hauntedcompostheap",
                            "Search",
                            near = CoordGrid(3105, 3360, 0),
                            radius = 30,
                            options = listOf("Trace proof: an option nobody offers"),
                        )
                    }
                )
            }
        val text = generateSequence(failure) { it.cause }.joinToString("\n") { it.message.orEmpty() }
        println("TRACE-PROOF " + text.replace(10.toChar(), 124.toChar()))
        assertTrue("TRACE op:" in text, "no TRACE op line:\n$text")
        assertTrue("quests.ernest" in text, "the claiming handler (quests.ernest...) is not named:\n$text")
        for (line in listOf("TRACE tile:", "TRACE quest:", "TRACE messages:", "TRACE options offered:", "TRACE inventory:")) {
            assertTrue(line in text, "missing '$line':\n$text")
        }
    }
}
