package org.rsmod.api.player.features

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState

/** rsmod-backlog#117 (owner 12-28): every skill's xp multiplier defaults to 1x; a set rate is kept. */
class SkillXpDefaultTest {
    @Test
    fun GameTestState.`a new player's Prayer rate is the personal rate, no skill default`() = runGameTest {
        assertEquals(null, skillXpDefault(stats.prayer))
        assertEquals(player.xpRate, player.skillXpRate(stats.prayer))
    }

    @Test
    fun GameTestState.`a Prayer rate the player set is kept`() = runGameTest {
        player.setSkillXpOverride(stats.prayer, 10.0)
        assertEquals(10.0, player.skillXpRate(stats.prayer))
    }
}
