package org.rsmod.api.player.features

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState

/** Ryan 2026-12-09: QuestGates defaults to ON; a stored choice is kept. */
class QuestGatesDefaultTest {
    @Test
    fun GameTestState.`a new player has quest gates active`() = runGameTest {
        assertEquals(true, player.isFeatureOn(Feature.QuestGates))
    }

    @Test
    fun GameTestState.`a stored off is kept and a stored on stays on`() = runGameTest {
        player.setFeature(Feature.QuestGates, false)
        assertEquals(false, player.isFeatureOn(Feature.QuestGates))
        player.setFeature(Feature.QuestGates, true)
        assertEquals(true, player.isFeatureOn(Feature.QuestGates))
    }
}
