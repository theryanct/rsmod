package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.map.CoordGrid

/**
 * NO_ROUTE diagnostics (strict triage 12-12, step 1): a failing walk says what its search saw,
 * and nothing else changes (the `[NO_ROUTE] no route from` prefix is byte-identical, so classes,
 * rows and baselines cannot move).
 *
 * Must pass: a far goal (Varrock square, ~210 tiles) fails with the prefix AND a
 * `[SEARCH expanded=1 cap=yes nearest=CoordGrid(0_..) d=.. blocked=..]` suffix when the node cap
 * is lowered to 1 (the fixture's only knob; the production cap is untouched); the suffix's field
 * format. The no-behaviour-change proof is the full strict run (rows, floors and steps_done
 * identical to the run before).
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class StrictNoRouteSearchTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - a failed walk reports what the search saw`() {
        PlaythroughMode.strict = true
        PlaythroughMode.strictMaxNodes = CAP
        val e =
            assertThrows<PlaythroughFailure> {
                runPlaythrough(
                    playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                        // The runner starts a test at its first stand tile: begin in Lumbridge (a declared
                        // teleport), then walk to the far goal under the 1-node cap.
                        standAt(START_TILE, teleport = true)
                        standAt(NO_MAP_TILE)
                    }
                )
            }
        val message = e.message.orEmpty()
        assertTrue("[NO_ROUTE] no route from " in message, "the prefix must stay: $message")
        val search = Regex("""\[SEARCH expanded=(\d+) cap=(yes|no) nearest=(\S+) d=(\S+) blocked=(\S+)]""").find(message)
        assertTrue(search != null, "expected a [SEARCH ..] suffix in: $message")
        val (expanded, cap, nearest, _, blocked) = search!!.destructured
        assertEquals(CAP, expanded.toInt(), "the search stops at the lowered cap: $message")
        assertEquals("yes", cap, message)
        assertTrue(nearest.startsWith("CoordGrid(0_"), "nearest is a level-0 tile: $message")
        assertTrue(blocked.isNotEmpty(), "blocked is always printed ('-' when no step is blocked): $message")
    }

    @Test
    fun `search stats describe an exhausted search and an empty one`() {
        val seen = StrictWalker.SearchStats(12, false, CoordGrid(3000, 3000, 0), 5, "1,0:wall").describe()
        assertEquals(
            " [SEARCH expanded=12 cap=no nearest=${CoordGrid(3000, 3000, 0)} d=5 blocked=1,0:wall]",
            seen,
        )
        assertEquals(
            " [SEARCH expanded=0 cap=yes nearest=none d=- blocked=-]",
            StrictWalker.SearchStats(0, true, null, 0, null).describe(),
        )
    }

    private companion object {
        /** One node: only the start is expanded, so no walk, transport or teleport edge can complete a route. */
        const val CAP = 1
        val START_TILE = CoordGrid(3222, 3218, 0)

        /** Varrock square from Lumbridge: ~210 tiles, far beyond a 1-node search. */
        val NO_MAP_TILE = CoordGrid(3213, 3428, 0)
    }
}
