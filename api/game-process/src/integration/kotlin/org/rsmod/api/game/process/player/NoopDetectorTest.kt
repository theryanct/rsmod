package org.rsmod.api.game.process.player

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.player.output.mes
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.factory.locTypeFactory
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/** "Handled but nothing happened" detector (no silent failures, Ryan 2026-11-29). */
class NoopDetectorTest {
    @Test
    fun GameTestState.`an op handler that changes nothing is reported`() =
        runGameTest(NoopTestScript::class) {
            val empty = placeMapLoc(CoordGrid(0, 50, 50, 30, 30), emptyCrate)
            player.teleport(CoordGrid(0, 50, 50, 30, 29))
            player.opLoc1(empty)
            advance(ticks = 2)
            assertTrue(
                NoopDetector.reportedKeys.any { it.contains("loc=${emptyCrate.id} ") },
                "noop handler not reported: ${NoopDetector.reportedKeys}",
            )
        }

    @Test
    fun GameTestState.`an op handler that sends a message is not reported`() =
        runGameTest(NoopTestScript::class) {
            val talky = placeMapLoc(CoordGrid(0, 50, 50, 30, 30), signpost)
            player.teleport(CoordGrid(0, 50, 50, 30, 29))
            player.opLoc1(talky)
            advance(ticks = 1)
            assertMessageSent(NoopTestScript.READ)
            assertTrue(
                NoopDetector.reportedKeys.none { it.contains("loc=${signpost.id} ") },
                "a handler that sent a message was reported as NOOP",
            )
        }

    @Test
    fun GameTestState.`a skilling loop's wait tick that re-ops its target is not reported`() =
        runGameTest(NoopTestScript::class) {
            val spot = placeMapLoc(CoordGrid(0, 50, 50, 30, 30), loopSpot)
            player.teleport(CoordGrid(0, 50, 50, 30, 29))
            player.opLoc1(spot)
            advance(ticks = 3)
            assertTrue(
                NoopDetector.reportedKeys.none { it.contains("loc=${loopSpot.id} ") },
                "a handler that queued its next loop tick was reported as NOOP",
            )
        }

    private class NoopTestScript : PluginScript() {
        override fun ScriptContext.startup() {
            onOpLoc1(emptyCrate) { /* bound but does nothing: the bug class */ }
            onOpLoc1(signpost) { mes(READ) }
            // A gathering loop's wait tick: nothing yet, just the next op queued (Fishing, Mining).
            onOpLoc1(loopSpot) { opLoc1(it.loc) }
        }

        companion object {
            const val READ = "It says hello."
        }
    }

    private companion object {
        // Unique ids: every test script in this module is loaded together (id 0 is taken).
        private val emptyCrate =
            locTypeFactory.create(id = 64_901) {
                name = "Empty crate"
                op[0] = "Search"
                width = 1
                length = 1
            }

        private val signpost =
            locTypeFactory.create(id = 64_902) {
                name = "Talky signpost"
                op[0] = "Read"
                width = 1
                length = 1
            }

        private val loopSpot =
            locTypeFactory.create(id = 64_903) {
                name = "Looping spot"
                op[0] = "Net"
                width = 1
                length = 1
            }
    }
}
