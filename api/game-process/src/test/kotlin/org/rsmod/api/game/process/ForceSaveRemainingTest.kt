package org.rsmod.api.game.process

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.game.entity.Player

class ForceSaveRemainingTest {
    @Test
    fun `only players without a logout under way are saved, and once`() {
        val stuck = Player()
        val leaving = Player().apply { loggingOut = true }
        val saved = mutableListOf<Player>()

        val players = listOf(stuck, leaving)
        assertEquals(listOf(stuck), players.forceSaveRemaining(false) { saved += it })
        assertEquals(emptyList<Player>(), players.forceSaveRemaining(false) { saved += it })

        assertEquals(listOf(stuck), saved)
    }

    /** The game thread hung, perhaps in the logout handler of the player who was leaving. */
    @Test
    fun `players whose logout hung are saved too`() {
        val players = listOf(Player(), Player().apply { loggingOut = true })
        val saved = mutableListOf<Player>()

        players.forceSaveRemaining(includeLeaving = true) { saved += it }

        assertEquals(players, saved)
    }
}
