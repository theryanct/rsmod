package org.rsmod.api.game.process.player

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.queues
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.stats.plugin.StatRegenScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.hit.HitType

/**
 * rsmod-backlog#1288: the hitpoints minute (StatRegenScript.healthRegen) used to heal a dying player at 0 to 1,
 * so every "0 hitpoints = dying" check (win scenes, the Nightmare Zone and Tempoross end timers) saw them alive.
 */
class HealthRegenWhileDyingTest {
    @Test
    fun GameTestState.`the minute heals nobody whose death is running, and the death still respawns them`() =
        runGameTest(StatRegenScript::class, PlayerHitScript::class, PlayerDeathScript::class) {
            player.setBaseLevel(stats.hitpoints, 50)
            player.setCurrentLevel(stats.hitpoints, 7)
            // The minute starts at login: it is due BEFORE_DUE + 1 ticks after the hit lands.
            relog()
            advance(ticks = constants.health_regen_interval - BEFORE_DUE)
            player.queueHit(delay = 1, type = HitType.Typeless, damage = 50)
            advance(ticks = 1)
            assertEquals(0, player.hitpoints) { "the lethal hit" }

            advance(ticks = BEFORE_DUE)
            assertTrue(player.isDelayed) { "the death should be running when the minute is due" }
            assertEquals(0, player.hitpoints) { "the minute healed a dying player" }

            advance(ticks = DEATH_TICKS)
            assertFalse(player.isDelayed) { "the death didn't end" }
            assertEquals(50, player.hitpoints) { "the death's respawn restores the hitpoints" }
        }

    @Test
    fun GameTestState.`at 0 with no death running, the minute gives the death that was cut short`() =
        runGameTest(StatRegenScript::class, PlayerHitScript::class, PlayerDeathScript::class) {
            player.setBaseLevel(stats.hitpoints, 50)
            relog()
            // As a death that something cancelled leaves them (#1284): 0 hitpoints, nothing queued or running.
            player.setCurrentLevel(stats.hitpoints, 0)
            check(queues.death !in player.queueList)
            advance(ticks = constants.health_regen_interval)
            assertEquals(0, player.hitpoints) { "the minute healed a player at 0" }

            advance(ticks = DEATH_TICKS)
            assertFalse(player.isDelayed) { "the death didn't end" }
            assertEquals(50, player.hitpoints) { "no death came: the player is still at 0" }
        }

    private companion object {
        /** Ticks from the lethal hit to the minute: the death queue starts one tick after the hit. */
        const val BEFORE_DUE = 3

        /** PlayerDeath: 1 queue tick, delay 2, the animation's delay 4, then the respawn; with room to spare. */
        const val DEATH_TICKS = 15
    }
}
