package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onEvent
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Triage L14: a pinned random value (`pinRandom`) belongs to the step that pinned it. Before, the
 * test world had one queue that any roller consumed: the Mage Training Arena's bonus-shape timer
 * (a GameLifecycle.LateCycle listener, `random.of(3)` every 40 ticks) took a pin meant for a quest
 * roll and crashed LunarNumbers / GiantDwarf (`others[13]`).
 *
 * [TickerScript] is that kind of consumer: it rolls `of(3)` in a LateCycle listener on every tick.
 *
 * Must pass: a ticker rolling while 13 is pinned gets an in-range value and the step's own roll
 * still gets 13 (fails on main: the ticker takes the 13). Must fail: an `of(3)` that does get the
 * pinned 13 throws, naming the caller.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class StrictPinIsolationTest {
    @AfterEach
    fun reset() {
        TickerScript.rolls.clear()
        TickerScript.sawTick = false
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - a world ticker does not take the step's pinned value`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, TickerScript::class) {
                pinRandom(13)
                server("let the ticker roll while 13 is pinned") { TickerScript.rolls.clear(); TickerScript.sawTick = false }
                // Ticks pass between steps: the ticker rolls of(3) on each of them.
                server("the step's own roll gets the pin") { _ ->
                    check(TickerScript.rolls.all { it in 0..2 }) { "the ticker rolled ${TickerScript.rolls}" }
                    check(TickerScript.sawTick) { "the ticker never rolled while 13 was pinned: nothing tested" }
                    val rolled = TickerScript.random.of(100)
                    check(rolled == 13) { "the step's roll got $rolled, not the pinned 13 (a ticker took it)" }
                }
            }
        )
        assertTrue(TickerScript.sawTick, "the ticker never rolled: the fixture tested nothing")
    }

    @Test
    fun GameTestState.`strict - a pinned value outside the roll's range throws, naming the caller`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, TickerScript::class) {
                pinRandom(13)
                server("of(3) on a pinned 13") { _ ->
                    val thrown = runCatching { TickerScript.random.of(3) }.exceptionOrNull()
                    check(thrown is IllegalStateException) { "expected the range check to throw, got $thrown" }
                    val message = thrown.message.orEmpty()
                    check("13" in message && "0..2" in message) { "message should name the value and range: $message" }
                    check("StrictPinIsolationTest" in message) { "message should name the caller: $message" }
                }
            }
        )
    }

    class TickerScript @Inject constructor(gameRandom: GameRandom) : PluginScript() {
        init {
            random = gameRandom
        }

        override fun ScriptContext.startup() {
            onEvent<GameLifecycle.LateCycle> {
                rolls += random.of(3)
                sawTick = true
            }
        }

        companion object {
            lateinit var random: GameRandom
            val rolls: MutableList<Int> = java.util.concurrent.CopyOnWriteArrayList()
            @Volatile var sawTick: Boolean = false
        }
    }
}
