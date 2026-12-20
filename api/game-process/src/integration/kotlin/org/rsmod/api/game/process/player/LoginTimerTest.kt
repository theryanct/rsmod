package org.rsmod.api.game.process.player

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.registry.player.PlayerRegistry
import org.rsmod.api.registry.player.isSuccess
import org.rsmod.api.script.onPlayerInit
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.script.onPlayerTimer
import org.rsmod.api.stats.plugin.StatRegenScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.capture.CaptureClient
import org.rsmod.api.testing.factory.timerTypeFactory
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/** A timer started at login runs its full time: it used to fire on the first tick of every login. */
class LoginTimerTest {
    @Test
    fun GameTestState.`timers started at login fire after their own time, not on the first tick`() =
        runInjectedGameTest(LoginTimerDeps::class, LoginTimerModule, LoginTimerScript::class) { deps ->
            val seen = deps.seen
            advance(ticks = 50)
            relog()
            seen.soft = 0
            seen.normal = 0

            advance(ticks = INTERVAL - 1)
            assertEquals(0 to 0, seen.soft to seen.normal) { "fired before its time" }
            advance(ticks = 1)
            assertEquals(1 to 1, seen.soft to seen.normal) { "didn't fire on time" }
            advance(ticks = INTERVAL)
            assertEquals(2 to 2, seen.soft to seen.normal) { "didn't go on at the same pace" }
        }

    @Test
    fun GameTestState.`a real login has the clock before the login scripts run`() =
        runInjectedGameTest(LoginTimerDeps::class, LoginTimerModule, LoginTimerScript::class) { deps ->
            advance(ticks = 50)
            val second = Player()
            second.coords = CoordGrid(0, 50, 50, 0, 0)
            second.client = CaptureClient()
            second.uuid = 1_000
            second.slotId = checkNotNull(deps.registry.nextFreeSlot())
            deps.seen.clockAtInit = null

            assertTrue(deps.registry.add(second).isSuccess())
            assertEquals(mapClock.cycle, deps.seen.clockAtInit)
        }

    @Test
    fun GameTestState.`logging in gives no hitpoint, the minute does`() =
        runGameTest(StatRegenScript::class) {
            player.setBaseLevel(stats.hitpoints, 50)
            player.setCurrentLevel(stats.hitpoints, 20)
            advance(ticks = 5)
            repeat(3) {
                relog()
                advance(ticks = 5)
                assertEquals(20, player.hitpoints) { "hitpoints after login ${it + 1}" }
            }

            relog()
            advance(ticks = constants.health_regen_interval - 1)
            assertEquals(20, player.hitpoints)
            advance(ticks = 1)
            assertEquals(21, player.hitpoints)
        }

    private class LoginTimerScript @Inject constructor(private val seen: Seen) : PluginScript() {
        override fun ScriptContext.startup() {
            onPlayerInit { seen.clockAtInit = player.currentMapClock }
            onPlayerLogin {
                player.softTimer(SOFT, INTERVAL)
                player.timer(NORMAL, INTERVAL)
            }
            onPlayerSoftTimer(SOFT) { seen.soft++ }
            onPlayerTimer(NORMAL) { seen.normal++ }
        }
    }

    private class LoginTimerDeps @Inject constructor(val seen: Seen, val registry: PlayerRegistry)

    private object LoginTimerModule : AbstractModule() {
        override fun configure() {
            bind(Seen::class.java).`in`(Scopes.SINGLETON)
        }
    }

    private data class Seen(var soft: Int = 0, var normal: Int = 0, var clockAtInit: Int? = null)

    private companion object {
        const val INTERVAL = 10

        // Far above the real ids: the test world also boots the game's own scripts, and 1 and 2 are theirs.
        val SOFT = timerTypeFactory.create(id = 99_001)
        val NORMAL = timerTypeFactory.create(id = 99_002)
    }
}
