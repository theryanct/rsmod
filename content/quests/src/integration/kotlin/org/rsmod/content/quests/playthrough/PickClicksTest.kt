package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.map.CoordGrid

/**
 * [PickClicks]' movement guard: a teleport inside a random pick's step fails it (the runner checks no movement there);
 * a move click's walk, tile by tile, passes.
 */
class PickClicksTest {
    @Test
    fun GameTestState.`a teleport inside a random pick fails it`() =
        runGameTest {
            player.teleport(START)
            advance()
            val pick = PickClicks(this, "guard check", mapLocs = null) { error("no interface here: $it") }
            player.teleport(START.translate(FAR, 0))
            val failure = assertThrows(IllegalStateException::class.java) { pick.tick() }
            assertTrue("with no transport clicked" in failure.message.orEmpty()) { failure.message }
        }

    @Test
    fun GameTestState.`a move click's walk inside a random pick passes`() =
        runGameTest {
            player.teleport(START)
            advance()
            val pick = PickClicks(this, "guard check", mapLocs = null) { error("no interface here: $it") }
            val to = START.translate(WALK, 0)
            pick.walk(to)
            assertEquals(to, player.coords)
            pick.done(to)
        }

    private companion object {
        val START = CoordGrid(3222, 3218, 0)
        const val FAR = 30
        const val WALK = 5
    }
}
