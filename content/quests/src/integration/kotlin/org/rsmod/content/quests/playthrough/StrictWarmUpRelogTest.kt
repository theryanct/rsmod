package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Player
import org.rsmod.game.type.varp.UnpackedVarpType
import org.rsmod.game.type.varp.VarpSaveRules
import org.rsmod.game.type.varp.VarpTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Runner limit L01 (strict triage 12-11): strict mode's warm-up relog before step 1 absorbs the
 * login scripts' catch-up for the test's setup, and nothing else.
 *
 * [LoginFixtureScript] stands in for a login script: [Mode.CATCH_UP] sets bit 2 of a perm varp the
 * setup holds (as a music backfill does for prerequisites marked complete), [Mode.DROP_BIT]
 * clears bit 0 of another perm varp on every login (a real persistence fault).
 *
 * Must pass: the catch-up in strict mode; a varp the login recounts (collection_count). Must fail: the same catch-up without the warm-up (the
 * plain runner, the control), a dropped bit after step 1 (still RELOG_LOSS), and a dropped bit in
 * the setup state (the warm-up does not hide it).
 *
 * [runSmallStrict] where the stand-in is all a test needs; the collection log's recount is a real login
 * script's, so that one runs in the full strict world.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class StrictWarmUpRelogTest {
    @AfterEach
    fun reset() {
        LoginFixtureScript.mode = Mode.OFF
        LoginFixtureScript.armed = false
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict warm-up absorbs a login catch-up of the setup state`() {
        LoginFixtureScript.mode = Mode.CATCH_UP
        PlaythroughMode.strict = true
        runSmallStrict(relogOnly(), catchUpSetup)
    }

    @Test
    fun GameTestState.`without the warm-up the same catch-up reads as lost on relog (control)`() {
        LoginFixtureScript.mode = Mode.CATCH_UP
        val e = assertThrows<PlaythroughFailure> { runPlaythrough(relogOnly(), catchUpSetup) }
        assertRelogLoss(e, CATCH_UP_VARP)
        assertTrue("$CATCH_UP_VARP 1 -> 5" in e.message.orEmpty(), "expected the catch-up in: ${e.message}")
    }

    @Test
    fun GameTestState.`strict - a bit dropped on a relog after step 1 is still RELOG_LOSS`() {
        // The login only drops the bit once the test armed it, in a step AFTER the warm-up (a server
        // step is not a setup step, so the warm-up runs before it and sees a clean login).
        LoginFixtureScript.mode = Mode.DROP_BIT_LATE
        PlaythroughMode.strict = true
        val e =
            assertThrows<PlaythroughFailure> {
                runSmallStrict(
                    playthrough(COOKS_ASSISTANT, CooksAssistant::class, LoginFixtureScript::class) {
                        setVarp(DROP_VARP, 3)
                        server("arm the dropping login") { _ -> LoginFixtureScript.armed = true }
                        relog()
                    }
                )
            }
        assertRelogLoss(e, DROP_VARP)
        assertTrue("$DROP_VARP 3 -> 2" in e.message.orEmpty(), "expected the dropped bit in: ${e.message}")
        assertTrue("strict warm-up" !in e.message.orEmpty(), "the warm-up caught it, not the later relog: ${e.message}")
    }

    @Test
    fun GameTestState.`strict - a bit the setup held and the warm-up drops is RELOG_LOSS`() {
        LoginFixtureScript.mode = Mode.DROP_BIT
        PlaythroughMode.strict = true
        val e =
            assertThrows<PlaythroughFailure> {
                runSmallStrict(relogOnly()) { LoginFixtureScript.set(player, DROP_VARP, 3) }
            }
        assertRelogLoss(e, DROP_VARP)
        assertTrue("strict warm-up" in e.message.orEmpty(), "expected the warm-up to report it: ${e.message}")
    }

    /**
     * The quest state is set inside the setup prefix (a chapter test starting mid-quest). The auto-relog
     * is skipped there (the warm-up relog covers it), so a login that drops a setup bit must still be
     * RELOG_LOSS, reported by the warm-up.
     */
    @Test
    fun GameTestState.`strict - a setup bit dropped by the login is caught by the warm-up when the setup changes the quest state`() {
        LoginFixtureScript.mode = Mode.DROP_BIT
        PlaythroughMode.strict = true
        val e =
            assertThrows<PlaythroughFailure> {
                runSmallStrict(
                    playthrough(COOKS_ASSISTANT, CooksAssistant::class, LoginFixtureScript::class) {
                        setVarp(DROP_VARP, 3)
                        setVarp("cookquest", 1)
                        relog()
                    }
                )
            }
        assertRelogLoss(e, DROP_VARP)
        assertTrue("strict warm-up" in e.message.orEmpty(), "expected the warm-up to report it: ${e.message}")
    }

    /** The setup state the catch-up adds to (a backfill only adds to what is there). */
    private val catchUpSetup: org.rsmod.api.testing.scope.GameTestScope.() -> Unit = {
        LoginFixtureScript.set(player, CATCH_UP_VARP, 1)
    }

    /** ClientOfKourend shape: the login clears bit 0 and sets bit 3 (3 -> 10 rises numerically). */
    @Test
    fun GameTestState.`strict - a bit cleared while a higher bit is set still reads as lost`() {
        LoginFixtureScript.mode = Mode.SWAP_BIT
        PlaythroughMode.strict = true
        val e =
            assertThrows<PlaythroughFailure> {
                runSmallStrict(relogOnly()) { LoginFixtureScript.set(player, DROP_VARP, 3) }
            }
        assertRelogLoss(e, DROP_VARP)
        assertTrue("$DROP_VARP 3 -> 10" in e.message.orEmpty(), "expected the swapped bits in: ${e.message}")
    }

    /** (a) A login may not raise the quest's own progress: the warm-up must not absorb it. */
    @Test
    fun GameTestState.`strict - a login that raises the quest state fails the warm-up`() {
        LoginFixtureScript.mode = Mode.RAISE_QUEST
        PlaythroughMode.strict = true
        val e = assertThrows<PlaythroughFailure> { runSmallStrict(relogOnly()) { LoginFixtureScript.armed = true } }
        assertEquals("RELOG_LOSS", strictFailureClass(e.message.orEmpty(), e), e.message)
        assertTrue("strict warm-up after step 0" in e.message.orEmpty(), "expected the label in: ${e.message}")
        assertTrue("quest state 0 -> 1" in e.message.orEmpty(), "expected the raised state in: ${e.message}")
    }

    /** (b) A collection log entry the setup held and the login lost is a loss, not a recount. */
    @Test
    fun GameTestState.`strict - a collection log entry lost across the warm-up fails it`() {
        LoginFixtureScript.mode = Mode.DROP_LOG
        PlaythroughMode.strict = true
        val e = assertThrows<PlaythroughFailure> { runSmallStrict(relogOnly()) { player.collectionLog.obtained[LOG_OBJ] = 1 } }
        assertEquals("RELOG_LOSS", strictFailureClass(e.message.orEmpty(), e), e.message)
        assertTrue("collection log obj $LOG_OBJ 1 -> 0" in e.message.orEmpty(), "expected the lost entry in: ${e.message}")
    }

    /** The login recount replaces the setup's quest points; the warm-up puts them back. */
    @Test
    fun GameTestState.`strict - the warm-up restores the setup's quest points after the login recount`() {
        LoginFixtureScript.mode = Mode.RECOUNT_QP
        PlaythroughMode.strict = true
        runSmallStrict(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, LoginFixtureScript::class) {
                setQuestPoints(55)
                server("qp after the warm-up") { player ->
                    check(LoginFixtureScript.get(player, "qp") == 55) { "qp reads ${LoginFixtureScript.get(player, "qp")}, not the setup's 55" }
                }
            }
        ) { LoginFixtureScript.armed = true }
    }

    /** Only the recounted qp_total varbits are exempt: tog_countdown (bits 10-19) is not. */
    @Test
    fun GameTestState.`strict - a non-derived bit cleared in qp_total is lost`() {
        LoginFixtureScript.mode = Mode.DROP_TOG
        PlaythroughMode.strict = true
        val e =
            assertThrows<PlaythroughFailure> {
                runSmallStrict(relogOnly()) {
                    LoginFixtureScript.set(player, "qp_total", LoginFixtureScript.get(player, "qp_total") or TOG_BITS)
                    LoginFixtureScript.armed = true
                }
            }
        assertRelogLoss(e, "qp_total")
    }

    /** The collection log is recounted at login (a test-set 7 reads 0): not setup state to lose. */
    @Test
    fun GameTestState.`strict - a varp the login recounts is not setup state`() {
        PlaythroughMode.strict = true
        runPlaythrough(relogOnly()) { LoginFixtureScript.set(player, COUNTER_VARP, 7) }
    }

    /**
     * The warm-up relog holds the pin queue, a fill and named ticker pins: the first step after it
     * still sees the value. [HoldProbeScript] rolls at every login and on every tick, so each of
     * these goes red if `pinsHeld` is removed (a login or a warm-up tick eats the value).
     */
    @Test
    fun GameTestState.`strict - a pin set before the warm-up reaches the first step`() {
        PlaythroughMode.strict = true
        runSmallStrict(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, HoldProbeScript::class) {
                pinRandom(777)
                server("first step rolls once") { _ ->
                    val rolled = HoldProbeScript.random.of(1000)
                    check(rolled == 777) { "the step's roll got $rolled, not the pinned 777 (a login ate it?)" }
                }
            }
        )
    }

    @Test
    fun GameTestState.`strict - a fill set before the warm-up reaches the first step`() {
        PlaythroughMode.strict = true
        HoldProbeScript.loginRolls.clear()
        runSmallStrict(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, HoldProbeScript::class) {
                fillRandom(555)
                server("first step rolls once") { _ ->
                    // A fill isn't used up by a read, so the step's own roll can't show that a login read it.
                    check(HoldProbeScript.loginRolls.size > 1) { "no login rolled in the warm-up: nothing tested" }
                    check(555 !in HoldProbeScript.loginRolls) { "a login read the fill: ${HoldProbeScript.loginRolls}" }
                    val rolled = HoldProbeScript.random.of(1000)
                    check(rolled == 555) { "the step's roll got $rolled, not the fill 555 (a login read it?)" }
                }
            }
        )
    }

    @Test
    fun GameTestState.`strict - a ticker pin set before the warm-up is not taken by its warm-up ticks`() {
        PlaythroughMode.strict = true
        HoldProbeScript.tickRolls.clear()
        runSmallStrict(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, HoldProbeScript::class) {
                // A nested class's frames read as its outer class ("StrictWarmUpRelogTest$HoldProbeScript..."
                // up to the first $), so the caller is named by that.
                pinTickerRandom("StrictWarmUpRelogTest", 777)
                server("no tick has taken the pin yet") { _ ->
                    check(777 !in HoldProbeScript.tickRolls) {
                        "a warm-up tick took the ticker pin: ${HoldProbeScript.tickRolls.take(8)}"
                    }
                }
            }
        )
        assertTrue(777 in HoldProbeScript.tickRolls, "the pin should reach the named ticker after the warm-up")
    }

    private fun relogOnly(): Playthrough =
        playthrough(COOKS_ASSISTANT, CooksAssistant::class, LoginFixtureScript::class) { relog() }

    private fun assertRelogLoss(e: PlaythroughFailure, varp: String) {
        val message = e.message.orEmpty()
        assertEquals("RELOG_LOSS", strictFailureClass(message, e), message)
        assertTrue("varp $varp" in message, "expected varp $varp in: $message")
    }

    enum class Mode {
        OFF,
        CATCH_UP,
        DROP_BIT,
        DROP_BIT_LATE,
        SWAP_BIT,
        RAISE_QUEST,
        DROP_LOG,
        RECOUNT_QP,
        DROP_TOG,
    }

    class LoginFixtureScript @Inject constructor(private val varpTypes: VarpTypeList) : PluginScript() {
        override fun ScriptContext.startup() {
            types = varpTypes
            onPlayerLogin {
                when (mode) {
                    Mode.OFF -> Unit
                    Mode.CATCH_UP -> set(player, CATCH_UP_VARP, get(player, CATCH_UP_VARP) or 4)
                    Mode.DROP_BIT -> set(player, DROP_VARP, get(player, DROP_VARP) and 1.inv())
                    // Clears bit 0, sets bit 3 (and keeps bit 1): 3 -> 10 rises numerically.
                    // Armed by the test's setup lambda: the world's first login (before the runner) must not raise it.
                    Mode.RAISE_QUEST -> if (armed && player.questState(COOKS_ASSISTANT) == 0) player.setQuestState(COOKS_ASSISTANT, 1)
                    Mode.RECOUNT_QP -> if (armed) set(player, "qp", 13)
                    Mode.DROP_TOG -> if (armed) set(player, "qp_total", get(player, "qp_total") and TOG_BITS.inv())
                    Mode.DROP_LOG -> player.collectionLog.obtained.clear()
                    Mode.DROP_BIT_LATE -> if (armed) set(player, DROP_VARP, get(player, DROP_VARP) and 1.inv())
                    Mode.SWAP_BIT -> set(player, DROP_VARP, (get(player, DROP_VARP) and 1.inv()) or 8)
                }
            }
        }

        companion object {
            @Volatile var mode: Mode = Mode.OFF
            @Volatile var armed: Boolean = false
            private lateinit var types: VarpTypeList

            private fun type(name: String): UnpackedVarpType {
                val type = types.values.firstOrNull { it.internalName == name } ?: error("no varp '$name'")
                check(VarpSaveRules.isSaved(type)) { "fixture varp '$name' must be a saved perm varp" }
                return type
            }

            fun get(player: Player, name: String): Int = player.vars[type(name)]

            fun set(player: Player, name: String, value: Int) = VarPlayerIntMapSetter.set(player, type(name), value)
        }
    }

    /** Rolls at every login (a step-phase roll) and on every tick (a ticker), recording both. */
    class HoldProbeScript @Inject constructor(gameRandom: GameRandom) : PluginScript() {
        init {
            random = gameRandom
        }

        override fun ScriptContext.startup() {
            onPlayerLogin { loginRolls += random.of(1000) }
            onEvent<GameLifecycle.LateCycle> { tickRolls += random.of(1000) }
        }

        companion object {
            lateinit var random: GameRandom
            val loginRolls: MutableList<Int> = java.util.concurrent.CopyOnWriteArrayList()
            val tickRolls: MutableList<Int> = java.util.concurrent.CopyOnWriteArrayList()
        }
    }

    private companion object {
        /** Perm varps no content script reads or writes (checked 12-12). */
        const val CATCH_UP_VARP = "hallowed_tools"
        const val DROP_VARP = "hunting_trail_basevar11"
        const val COUNTER_VARP = "collection_count"
        const val LOG_OBJ = 4151
        const val TOG_BITS = 0x3FF shl 10
    }
}
