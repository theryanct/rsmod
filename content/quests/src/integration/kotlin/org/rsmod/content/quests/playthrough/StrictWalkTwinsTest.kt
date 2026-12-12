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
 *    closed `trapdoor` (1579, 'Open'). The walker opens it for real, then climbs down (also the
 *    Draynor sewer: `vampire_trap1` -> `vampire_trap2`, TrapdoorFallback's Open). Must fail: an
 *    Open that does nothing is TRANSPORT_BROKEN, never walked or teleported past. (The control
 *    binds Draynor's `vampire_trap1`, which no script binds: 1579's Open is PriestInPeril's, and a
 *    second binding would break the all-scripts world; each strict test asserts that world.)
 * B. The Port Phasmatys barrier rows are on `ahoy_town_barrier` (16105, 'Pay-toll(2-Ecto)'); the
 *    map holds `ahoy_town_barrier_multi`, whose base type has no ops. The op is read from the form
 *    the player is shown (ahoy_questvar 0-7). Must fail: at 8 the shown form
 *    (`ahoy_town_barrier_post_quest`, 'Pass' only) lacks the op, so the row stays unusable. Rows
 *    on a multiloc's own (parent) id, as TransportFallback keys them (troll cave 6440, soul-bane
 *    rift rope 13968), keep reading the parent's ops.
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
        runPlaythrough(down(PATERDOMUS_ROW_ORIGIN, UNDER_PATERDOMUS))
        assertAllScripts()
    }

    @Test
    fun GameTestState.`strict - the Draynor sewer trapdoor is opened by its fallback Open`() {
        PlaythroughMode.strict = true
        runPlaythrough(down(DRAYNOR_ROW_ORIGIN, UNDER_DRAYNOR))
        assertAllScripts()
    }

    @Test
    fun GameTestState.`strict - a closed trapdoor whose Open does nothing is TRANSPORT_BROKEN`() {
        PlaythroughMode.strict = true
        val e = assertThrows<PlaythroughFailure> { runPlaythrough(down(DRAYNOR_ROW_ORIGIN, UNDER_DRAYNOR, StuckTrapdoorScript::class)) }
        assertAllScripts()
        val message = e.message.orEmpty()
        assertTrue("[TRANSPORT_BROKEN]" in message, message)
        assertTrue("'Open' on vampire_trap1" in message, message)
    }

    @Test
    fun GameTestState.`a row on a multiloc's own id reads the parent's ops`() =
        runInjectedGameTest(PlaythroughDeps::class) { deps ->
            val tile = CoordGrid(0, 50, 50, 10, 10)
            allocZoneCollision(tile)
            val loc = placeMapLoc(tile, findLocTypes { it.internalName == "soulbane_falloff2_rope_multi" }.first())
            // soulbane_riftrope_pres 0 shows soulbane_falloff2, not the row's loc (13968).
            assertTrue(shownLocType(locTypes, deps.locInteractions, player, loc).id != loc.id)
            val slot = shownEdgeSlot(locTypes, deps.locInteractions, player, loc, loc.id) { it == "Enter" }
            assertEquals(1, slot)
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

    /** From a trapdoor row's origin to its landing below. */
    private fun down(from: CoordGrid, to: CoordGrid, vararg extra: kotlin.reflect.KClass<out PluginScript>): Playthrough =
        playthrough(COOKS_ASSISTANT, CooksAssistant::class, *extra) {
            standAt(from, teleport = true)
            standAt(to)
        }

    /** The strict world loaded every live script (not the hand-picked fallback set). */
    private fun assertAllScripts() {
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    private fun GameTestScope.barrier(): BoundLocInfo {
        val tile = CoordGrid(0, 50, 50, 10, 10)
        allocZoneCollision(tile)
        return placeMapLoc(tile, findLocTypes { it.internalName == "ahoy_town_barrier_multi" }.first())
    }

    private fun GameTestScope.locId(name: String): Int = findLocTypes { it.internalName == name }.first().id

    /** Binds the closed Draynor sewer trapdoor's Open to a no-op (the control). */
    class StuckTrapdoorScript @Inject constructor(private val locTypes: LocTypeList) : PluginScript() {
        override fun ScriptContext.startup() {
            val trapdoor = locTypes.values.first { it.internalName == "vampire_trap1" }
            onLocOpLabel(locTypes, trapdoor, "Open") { mes("It's stuck.") }
        }
    }

    private companion object {
        const val TOLL = "Pay-toll(2-Ecto)"
        // loc_transports.tsv: 1581 'Climb-down' 3405,3506 -> 3405,9906; 6435 3118,3243 -> 3118,9644.
        val PATERDOMUS_ROW_ORIGIN = CoordGrid(3405, 3506, 0)
        val UNDER_PATERDOMUS = CoordGrid(3405, 9906, 0)
        val DRAYNOR_ROW_ORIGIN = CoordGrid(3118, 3243, 0)
        val UNDER_DRAYNOR = CoordGrid(3118, 9644, 0)
    }
}
