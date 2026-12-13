package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.map.CoordGrid

/**
 * Corsair Cove: Captain Tock's ship is a level-1 deck (railings at z 2834 / 2838; level 0 there is
 * the hull). The only way up is the ship's plank, loc 31756 `ds2_corsair_cove_shipplank` (Cross), one
 * on the pier at 2578,2839,0 and one on the deck at 2578,2838,1. Shortest Path records no row for it,
 * so loc_transports_hand.tsv carries both. Must fail without them: the strict walker has no route from
 * the beach to the deck, so Tock (who stands on it at 15-59, Quest Helper talkToTockShip 2574,2835,1)
 * is out of reach.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class StrictWalkCorsairDeckTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - the cove ship's deck is reached over its plank`() {
        PlaythroughMode.strict = true
        runPlaythrough(walk(BEACH, DECK))
        assertAllScripts()
        assertPlankOnly()
    }

    @Test
    fun GameTestState.`strict - the cove ship's deck is left over its plank`() {
        PlaythroughMode.strict = true
        runPlaythrough(walk(DECK, BEACH))
        assertAllScripts()
        assertPlankOnly()
    }

    private fun walk(from: CoordGrid, to: CoordGrid): Playthrough =
        playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
            standAt(from, teleport = true)
            standAt(to)
        }

    /**
     * Exactly one transport: the plank. Without its rows the walker still finds a way round (a
     * teleport and the Musa Point charter, 2 transports), so this is what makes the test fail.
     */
    private fun assertPlankOnly() {
        assertEquals(1, PlaythroughMode.strictTransports, "transports used (the plank only)")
    }

    /** The strict world loaded every live script (not the hand-picked fallback set). */
    private fun assertAllScripts() {
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    private companion object {
        /** The beach by Ithoi's hut, beside the driftwood (CorsairCursePlaythroughTest DRIFTWOOD is its 2x2 corner). */
        val BEACH = CoordGrid(2531, 2836, 0)
        /** Tock's ship's deck, east of the wheel at 2575,2836 (CorsairCurse.COVE_LANDING). */
        val DECK = CoordGrid(2576, 2836, 1)
    }
}
