package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onEvent
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.playthrough.fake.GameCycle
import org.rsmod.content.quests.playthrough.fake.NpcWanderModeProcessor
import org.rsmod.content.quests.playthrough.fake.OtherTickerProcess
import org.rsmod.content.quests.playthrough.fake.PlayerMainProcess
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
 *
 * The first test runs in the full strict world, among the live server's own tickers; the rest need only
 * [TickerScript] ([runSmallStrict]).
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
        runSmallStrict(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, TickerScript::class) {
                pinRandom(13)
                server("of(3) on a pinned 13") { _ ->
                    val thrown =
                        runCatching { GameCycle().tick { PlayerMainProcess().roll(TickerScript.random, 3) } }
                            .exceptionOrNull()
                    check(thrown is IllegalStateException) { "expected the range check to throw, got $thrown" }
                    val message = thrown.message.orEmpty()
                    check("13" in message && "0..2" in message) { "message should name the value and range: $message" }
                    check("PlayerMainProcess" in message) { "message should name the caller: $message" }
                    // The rejected pin stays queued; a roll it fits takes it, so the run ends clean.
                    val taken = GameCycle().tick { PlayerMainProcess().roll(TickerScript.random, 100) }
                    check(taken == 13) { "the pending 13 should go to the next roll that fits, got $taken" }
                }
            }
        )
    }

    /**
     * The allow-list classifies by the simple names of the frames on the stack. These stand-ins are
     * named like the engine classes (an npc wander roll under GameCycle / NpcWanderModeProcessor, a
     * player roll under GameCycle / PlayerMainProcess) so the classifier is tested without spawning
     * npcs. If the engine classes are renamed the allow-list fails closed, and the pin test below
     * for the real step roll still holds.
     */
    @Test
    fun GameTestState.`strict - a wandering npc takes no pin, the player phase does`() {
        PlaythroughMode.strict = true
        runSmallStrict(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, TickerScript::class) {
                pinRandom(99)
                server("npc wander roll under the cycle, then the player phase roll") { _ ->
                    val npcRoll = GameCycle().tick { NpcWanderModeProcessor().roll(TickerScript.random) }
                    check(npcRoll != 99) { "the wandering npc took the pin (got $npcRoll)" }
                    val playerRoll = GameCycle().tick { PlayerMainProcess().roll(TickerScript.random) }
                    check(playerRoll == 99) { "the player phase roll got $playerRoll, not the pinned 99" }
                }
            }
        )
    }

    @Test
    fun GameTestState.`strict - a ticker pin goes only to its named caller, a step pin never to a ticker`() {
        PlaythroughMode.strict = true
        runSmallStrict(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, TickerScript::class) {
                pinTickerRandom("NpcWanderModeProcessor", 1000)
                pinRandom(1500)
                server("each roll under its own roller") { _ ->
                    val other = GameCycle().tick { OtherTickerProcess().roll(TickerScript.random, 2000) }
                    check(other != 1000 && other != 1500) { "another ticker took a pin (got $other)" }
                    val step = GameCycle().tick { PlayerMainProcess().roll(TickerScript.random, 2000) }
                    check(step == 1500) { "the step roll got $step, not its pinned 1500" }
                    val wander = GameCycle().tick { NpcWanderModeProcessor().roll(TickerScript.random, 2000) }
                    check(wander == 1000) { "the named ticker got $wander, not its pinned 1000" }
                }
            }
        )
    }

    @Test
    fun GameTestState.`strict - an unused ticker pin fails the run`() {
        PlaythroughMode.strict = true
        val e =
            assertThrows<PlaythroughFailure> {
                runSmallStrict(
                    playthrough(COOKS_ASSISTANT, CooksAssistant::class, TickerScript::class) {
                        pinTickerRandom("NoSuchRoller", 5)
                        server("nothing rolls for the pin") { _ -> }
                    }
                )
            }
        assertTrue("[UNUSED_PINS]" in e.message.orEmpty(), "expected the unused-pin failure: ${e.message}")
    }

    @Test
    fun GameTestState.`strict - a fill nothing reads fails, one read once does not`() {
        PlaythroughMode.strict = true
        val e =
            assertThrows<PlaythroughFailure> {
                runSmallStrict(
                    playthrough(COOKS_ASSISTANT, CooksAssistant::class, TickerScript::class) {
                        fillRandom(5)
                        server("nothing rolls for the fill") { _ -> }
                    }
                )
            }
        assertTrue("[UNUSED_PINS]" in e.message.orEmpty(), "expected the unused-fill failure: ${e.message}")
        runSmallStrict(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, TickerScript::class) {
                fillRandom(5)
                server("one roll reads the fill") { _ ->
                    val read = GameCycle().tick { PlayerMainProcess().roll(TickerScript.random, 100) }
                    check(read == 5) { "the fill gave $read, not 5" }
                }
            }
        )
    }

    @Test
    fun GameTestState.`strict - a fill outside the roll's range throws, an in-range one is read`() {
        PlaythroughMode.strict = true
        runSmallStrict(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, TickerScript::class) {
                fillRandom(13)
                server("a fill of 13 on of(3) throws, then an in-range roll reads it") { _ ->
                    val thrown =
                        runCatching { GameCycle().tick { PlayerMainProcess().roll(TickerScript.random, 3) } }
                            .exceptionOrNull()
                    check(thrown is IllegalStateException) { "expected the fill's range check to throw, got $thrown" }
                    val message = thrown.message.orEmpty()
                    check("fill value 13" in message && "0..2" in message) { "message should name the fill and range: $message" }
                    val read = GameCycle().tick { PlayerMainProcess().roll(TickerScript.random, 100) }
                    check(read == 13) { "the in-range roll should read the fill, got $read" }
                }
            }
        )
    }

    @Test
    fun GameTestState.`strict - an unused pin fails the run`() {
        PlaythroughMode.strict = true
        val e =
            assertThrows<PlaythroughFailure> {
                runSmallStrict(
                    playthrough(COOKS_ASSISTANT, CooksAssistant::class, TickerScript::class) {
                        pinRandom(5)
                        server("nothing rolls for the pin") { _ -> }
                    }
                )
            }
        assertTrue("[UNUSED_PINS]" in e.message.orEmpty(), "expected the unused-pin failure: ${e.message}")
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
