package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.vampyreslayer.VampyreSlayer
import org.rsmod.content.quests.vampyreslayer.VampyreSlayer.Companion.VAMPYRE_SLAYER
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Vampyre Slayer, one step per OSRS Wiki Quick guide step: Morgan in Draynor Village, garlic from
 * his upstairs cupboard, Dr Harlow's stake (for a beer) in the Blue Moon Inn, then the coffin in
 * the Draynor Manor basement and Count Draynor killed with a stake and a hammer carried. Npc
 * coords are the world spawns (`npcs.toml`); loc coords are the Wiki map's.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class VampyreSlayerPlaythroughTest {
    @Test
    fun GameTestState.`vampyre slayer playthrough`() =
        runPlaythrough(
            playthrough(VAMPYRE_SLAYER, *SCRIPTS) {
                toHarlowAsked()
                // Quick guide 4: talk to him again with a beer; he hands over the stake.
                give("beer")
                talk("dr_harlow", options = listOf(HERE_YOU_GO, BEST_GET_GOING))
                expectState(STAKE)
                expectCarrying("stake")
                expectNotCarrying("beer")
                // Quick guide 5-7: the basement coffin, then the Count with stake and hammer.
                give("hammer")
                locOp("vampcoffin", "Open", near = COFFIN, radius = 3)
                kill("count_draynor", at = COUNT, scripted = true)
                expectComplete()
                expectNotCarrying("stake")
                expectCarrying("hammer")
            }
        )

    /*
     * BUG (VampyreSlayer.kt:137 vs :153): talkHarlow deletes the beer inside the "You give a beer
     * to Dr Harlow." box hook, but gives the stake and sets state 2 only after runQuestSection
     * returns (no `finally`). Closing the chat at the beer box (or anywhere before the stake box)
     * cancels the section: the beer is gone, no stake, state still 1, and the next talk asks for
     * another beer. Fix: grant the stake/state in a `finally` (as KnightsSword / Doric do), or
     * take the beer at the stake box.
     */
    @Disabled("Vampyre Slayer: closing at Dr Harlow's beer box loses the beer, no stake")
    @Test
    fun GameTestState.`vampyre slayer close the beer hand-in then talk again`() =
        runPlaythrough(
            playthrough(VAMPYRE_SLAYER, *SCRIPTS) {
                toHarlowAsked()
                give("beer")
                talk("dr_harlow", options = listOf(HERE_YOU_GO), closeAt = CloseAt.Box)
                // The beer leaves only with the stake.
                expectCarrying("beer")
                talk("dr_harlow", options = listOf(HERE_YOU_GO, BEST_GET_GOING))
                expectState(STAKE)
                expectCarrying("stake")
                expectNotCarrying("beer")
            }
        )

    /** Quick guide 1-3: Morgan, the garlic, Dr Harlow (no beer yet). */
    private fun PlaythroughBuilder.toHarlowAsked() {
        // Quick guide 1: Morgan in Draynor Village (the low-combat warning box is clicked through).
        talk(
            "morgan",
            at = MORGAN,
            options = listOf("Yes.", "Alright, I'll see about paying him a visit."),
        )
        expectState(STARTED)
        // Quick guide 2: garlic from the cupboard upstairs in Morgan's house.
        locOp("garliccupboardshut", "Open", near = CUPBOARD, radius = 3)
        locOp("garliccupboardopen", "Search", near = CUPBOARD, radius = 3)
        expectCarrying("garlic")
        // Quick guide 3: Dr Harlow in the Blue Moon Inn wants a beer first.
        talk("dr_harlow", at = HARLOW, options = listOf("I need your help dealing with a vampyre."))
        expectState(STARTED)
    }

    private companion object {
        val SCRIPTS =
            arrayOf<KClass<out PluginScript>>(
                VampyreSlayer::class,
                NpcHitScript::class,
                NpcDeathScript::class,
            )

        /** The `vampire` varp's stages (VampyreSlayer's KDoc: 1 Morgan asked, 2 stake given). */
        const val STARTED = 1
        const val STAKE = 2

        val MORGAN = coords("0_48_51_27_5")
        val HARLOW = coords("0_50_53_22_5")
        /** Morgan's garlic cupboard, first floor (Wiki map 3096,3269 L1). */
        val CUPBOARD = CoordGrid(3096, 3269, 1)
        /** Count Draynor's coffin, Draynor Manor basement (Wiki map 3078,9776). */
        val COFFIN = CoordGrid(3078, 9776, 0)
        /** Where the test spawns the Count to kill, beside the coffin. */
        val COUNT = CoordGrid(3078, 9774, 0)

        const val HERE_YOU_GO = "Yes, here you go."
        const val BEST_GET_GOING = "I'd best get going."
    }
}

