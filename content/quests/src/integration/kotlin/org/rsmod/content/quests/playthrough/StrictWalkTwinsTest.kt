package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Strict walker: transport rows whose loc the map shows in another form (strict diag 49022100428,
 * the five Morytania quests stranded on the Port Phasmatys charter deck).
 *
 * A. The Paterdomus trapdoor row is on `trapdoor_open` (1581, 'Climb-down'); the map holds the
 *    closed `trapdoor` (1579, 'Open'). The walker opens it for real, then climbs down. Must fail:
 *    an Open that does nothing is TRANSPORT_BROKEN, never walked or teleported past.
 * B. The Port Phasmatys barrier rows are on `ahoy_town_barrier` (16105, 'Pay-toll(2-Ecto)'); the
 *    map holds `ahoy_town_barrier_multi`, whose base type has no ops. The op is read from the form
 *    the player is shown (ahoy_questvar 0-7). Must fail: at 8 the shown form
 *    (`ahoy_town_barrier_post_quest`, 'Pass' only) lacks the op, so the row stays unusable.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class StrictWalkTwinsTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - a row on an open trapdoor is reached by opening its closed form`() {
        PlaythroughMode.strict = true
        runPlaythrough(underPaterdomus())
    }

    @Test
    fun GameTestState.`strict - a closed trapdoor whose Open does nothing is TRANSPORT_BROKEN`() {
        PlaythroughMode.strict = true
        val e = assertThrows<PlaythroughFailure> { runPlaythrough(underPaterdomus(StuckTrapdoorScript::class)) }
        val message = e.message.orEmpty()
        assertTrue("[TRANSPORT_BROKEN]" in message, message)
        assertTrue("'Open' on trapdoor" in message, message)
    }

    @Test
    fun GameTestState.`the barrier's toll op is read from the form the player is shown`() =
        runInjectedGameTest(PlaythroughDeps::class) { deps ->
            val loc = barrier()
            // The old read (the base type's ops) had no toll op: the row was TRANSPORT_MISSING.
            assertTrue(locTypes[loc].op.none { it == TOLL }, "the base multiloc has '$TOLL' itself: ${locTypes[loc].op}")
            val slot = shownEdgeSlot(locTypes, deps.locInteractions, player, loc, locId("ahoy_town_barrier")) { it == TOLL }
            assertEquals(4, slot)
        }

    @Test
    fun GameTestState.`a shown barrier form without the toll op stays unusable`() =
        runInjectedGameTest(PlaythroughDeps::class) { deps ->
            val loc = barrier()
            val questvar = deps.varBitTypes.types.getValue(PlaythroughNames.varbit("ahoy_questvar"))
            VarPlayerIntMapSetter.set(player, questvar, 8)
            val slot = shownEdgeSlot(locTypes, deps.locInteractions, player, loc, locId("ahoy_town_barrier")) { it == TOLL }
            assertNull(slot, "ahoy_questvar 8 shows ahoy_town_barrier_post_quest, which has no '$TOLL'")
        }

    /** From the trapdoor row's origin (3405,3506) to its landing under the temple (3405,9906). */
    private fun underPaterdomus(vararg extra: kotlin.reflect.KClass<out PluginScript>): Playthrough =
        playthrough(COOKS_ASSISTANT, CooksAssistant::class, *extra) {
            standAt(TRAPDOOR_ROW_ORIGIN, teleport = true)
            standAt(UNDER_TRAPDOOR)
        }

    private fun GameTestScope.barrier(): BoundLocInfo {
        val tile = CoordGrid(0, 50, 50, 10, 10)
        allocZoneCollision(tile)
        return placeMapLoc(tile, findLocTypes { it.internalName == "ahoy_town_barrier_multi" }.first())
    }

    private fun GameTestScope.locId(name: String): Int = findLocTypes { it.internalName == name }.first().id

    /** Binds the closed Paterdomus trapdoor's Open to a no-op (the control). */
    class StuckTrapdoorScript @Inject constructor(private val locTypes: LocTypeList) : PluginScript() {
        override fun ScriptContext.startup() {
            val trapdoor = locTypes.values.first { it.internalName == "trapdoor" }
            onLocOpLabel(locTypes, trapdoor, "Open") { mes("It's stuck.") }
        }
    }

    private companion object {
        const val TOLL = "Pay-toll(2-Ecto)"
        val TRAPDOOR_ROW_ORIGIN = CoordGrid(3405, 3506, 0)
        val UNDER_TRAPDOOR = CoordGrid(3405, 9906, 0)
    }
}
