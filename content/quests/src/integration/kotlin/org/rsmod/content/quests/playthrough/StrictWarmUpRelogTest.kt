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
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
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
 * Must pass: the catch-up in strict mode; a counter varp (collection_count) rising 7 -> 8. Must fail: the same catch-up without the warm-up (the
 * plain runner, the control), a dropped bit after step 1 (still RELOG_LOSS), and a dropped bit in
 * the setup state (the warm-up does not hide it).
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class StrictWarmUpRelogTest {
    @AfterEach
    fun reset() {
        LoginFixtureScript.mode = Mode.OFF
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict warm-up absorbs a login catch-up of the setup state`() {
        LoginFixtureScript.mode = Mode.CATCH_UP
        PlaythroughMode.strict = true
        runPlaythrough(relogOnly(), catchUpSetup)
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
        LoginFixtureScript.mode = Mode.DROP_BIT
        PlaythroughMode.strict = true
        val e =
            assertThrows<PlaythroughFailure> {
                runPlaythrough(
                    playthrough(COOKS_ASSISTANT, CooksAssistant::class, LoginFixtureScript::class) {
                        setVarp(DROP_VARP, 3)
                        relog()
                    }
                )
            }
        assertRelogLoss(e, DROP_VARP)
        assertTrue("$DROP_VARP 3 -> 2" in e.message.orEmpty(), "expected the dropped bit in: ${e.message}")
    }

    @Test
    fun GameTestState.`strict - a bit the setup held and the warm-up drops is RELOG_LOSS`() {
        LoginFixtureScript.mode = Mode.DROP_BIT
        PlaythroughMode.strict = true
        val e =
            assertThrows<PlaythroughFailure> {
                runPlaythrough(relogOnly()) { LoginFixtureScript.set(player, DROP_VARP, 3) }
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
                runPlaythrough(relogOnly()) { LoginFixtureScript.set(player, DROP_VARP, 3) }
            }
        assertRelogLoss(e, DROP_VARP)
        assertTrue("$DROP_VARP 3 -> 10" in e.message.orEmpty(), "expected the swapped bits in: ${e.message}")
    }

    /** A real counter may rise across the warm-up even when the +1 clears low bits (7 -> 8). */
    @Test
    fun GameTestState.`strict - a counter varp may rise across the warm-up`() {
        LoginFixtureScript.mode = Mode.COUNT_UP
        PlaythroughMode.strict = true
        runPlaythrough(relogOnly()) { LoginFixtureScript.set(player, COUNTER_VARP, 7) }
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
        SWAP_BIT,
        COUNT_UP,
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
                    Mode.SWAP_BIT -> set(player, DROP_VARP, (get(player, DROP_VARP) and 1.inv()) or 8)
                    Mode.COUNT_UP -> set(player, COUNTER_VARP, get(player, COUNTER_VARP).let { if (it < 8) it + 1 else it })
                }
            }
        }

        companion object {
            @Volatile var mode: Mode = Mode.OFF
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

    private companion object {
        /** Perm varps no content script reads or writes (checked 12-12). */
        const val CATCH_UP_VARP = "hallowed_tools"
        const val DROP_VARP = "hunting_trail_basevar11"
        const val COUNTER_VARP = "collection_count"
    }
}
