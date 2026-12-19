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
        assertEquals(listOf(stuck), players.forceSaveRemaining { saved += it })
        assertEquals(emptyList<Player>(), players.forceSaveRemaining { saved += it })

        assertEquals(listOf(stuck), saved)
    }
}
