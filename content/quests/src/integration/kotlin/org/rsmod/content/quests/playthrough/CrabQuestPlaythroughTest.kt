package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.crabquest.CrabQuest
import org.rsmod.content.quests.crabquest.CrabQuest.Companion.CRAB_QUEST
import org.rsmod.map.CoordGrid

/**
 * Crab Quest, one step per OSRS Wiki Quick guide step: the strange bottle on Dognose Island, the
 * nine shells, the flotsam and the instrument, the crab hunt and the ceremony.
 *
 * Not driven: picking up the shells and the big fishing net (the quest drops them as the player's
 * own ground objs; they are given here, and [CrabShellsTest] picks them up), and the four crabs too
 * scared to come out until you've sat down beside them (the "Sit down" emote isn't driven). The
 * six crabs that come out on a plain Investigate are enough leaders for the ceremony.
 */
@Execution(ExecutionMode.SAME_THREAD)
class CrabQuestPlaythroughTest {
    @Test
    fun GameTestState.`crab quest playthrough`() =
        runPlaythrough(
            playthrough(CRAB_QUEST, CrabQuest::class) {
                // Requirements: Sailing 40, Fishing 30 and Pandemonium (`sailing_intro` 50).
                setLevel("sailing", 40)
                setLevel("fishing", 30)
                setVarbit("sailing_intro", 50)
                // Drink from the bottle on the beach of Dognose Island.
                locOp(
                    "crab_bottle_multi",
                    "Drink",
                    near = BOTTLE,
                    options = listOf("Yes."),
                    expectDialogue = true,
                )
                expectState(5)
                // Speak to the crab on the beach.
                talk("crab_maincrab", at = MAIN_CRAB)
                // QH 25: he wants the shells.
                expectState(25)
                // Collect all nine shells (seven good, two he throws back) and give them to him.
                for (shell in 1..7) give("crab_shell_$shell")
                give("crab_shell_bad1")
                give("crab_shell_bad2")
                talk("crab_maincrab")
                expectState(35)
                for (shell in 1..7) expectVarbit("crab_seashell_$shell", 1)
                expectNotCarrying("crab_shell_1")
                expectNotCarrying("crab_shell_bad1")
                // The big fishing net, then the flotsam three times. Not random: each cast gives the
                // next piece (bowstring, barrel, plank) as game messages, not a dialogue.
                give("big_net")
                npcOp("crab_flotsam_multi", "Net", at = FLOTSAM, expectDialogue = false)
                expectCarrying("crab_bowstring")
                npcOp("crab_flotsam_multi", "Net", expectDialogue = false)
                expectCarrying("crab_barrel")
                npcOp("crab_flotsam_multi", "Net", expectDialogue = false)
                expectCarrying("crab_plank")
                expectVarbit("crab_floatsam_hidden", 3)
                // Plank on bowstring: the instrument.
                useOnHeld("crab_plank", "crab_bowstring", expectDialogue = true)
                expectCarrying("crab_bass")
                expectNotCarrying("crab_plank")
                // QH 40: the instrument made, not yet shown.
                expectState(40)
                // Give it to the crab, name it and show him how to play it.
                talk("crab_maincrab", options = listOf("A bass.", "Let me show you!"))
                expectState(47)
                expectNotCarrying("crab_bass")
                // The name is picked after the hand-in box: a chat closed there leaves the default.
                expectVarbit("crab_bassname", 2, plainOnly = true)
                // The beach's named-instrument loc reads the crab_temp mirror (it was never written).
                expectVarbit("crab_main_temp", 47)
                expectVarbit("crab_bassname_temp", 2, plainOnly = true)
                relog()
                expectVarbit("crab_bassname_temp", 2, plainOnly = true)
                // Investigate the trees and bushes: six crabs come out and join the practice.
                investigate("crab_palm_update02", WESTERN_PALM)
                expectVarbit("crab_recruited_bandmate_4", 1)
                investigate("crab_palm_update03", PALM_EAST)
                expectVarbit("crab_recruited_bandmate_5", 1)
                investigate("crab_palm_update01", PALM_NORTH_EAST)
                expectVarbit("crab_recruited_bandmate_6", 1)
                investigate("crab_groundcover_plant4_withered", PLANT)
                expectVarbit("crab_recruited_bandmate_9", 1)
                investigate("crab_enakh_leaflessbush", WESTERN_BUSH)
                expectVarbit("crab_recruited_bandmate_10", 1)
                expectState(47)
                investigate("crab_enakh_leaflessbush", EASTERN_BUSH)
                expectVarbit("crab_recruited_bandmate_11", 1)
                expectState(50)
                // Back to the crab at practice: wait for the other leaders; the rave and ceremony.
                talk(
                    "crab_maincrab_practising",
                    at = PRACTISING_CRAB,
                    options = listOf("Wait for leaders to turn up."),
                )
                expectComplete()
                expectCarrying("crab_shell_container")
            }
        )

    /** Without Sailing 40, Fishing 30 and Pandemonium the bottle won't start the quest. */
    @Test
    fun GameTestState.`crab quest needs the requirements`() =
        runPlaythrough(
            playthrough(CRAB_QUEST, CrabQuest::class) {
                locOp("crab_bottle_multi", "Drink", near = BOTTLE)
                expectState(0)
            }
        )

    private fun PlaythroughBuilder.investigate(loc: String, at: CoordGrid) {
        locOp(loc, "Investigate", near = at, radius = 1, expectDialogue = true)
    }

    private companion object {
        val BOTTLE = CoordGrid(3055, 2638, 0)
        val MAIN_CRAB = coords("0_47_41_48_14")
        val PRACTISING_CRAB = coords("0_47_41_44_14")
        val FLOTSAM = coords("0_47_41_40_8")

        /** The quest's `Spot` tiles (its trees are swapped in while dreaming). */
        val WESTERN_PALM = CoordGrid(3037, 2647, 0)
        val PALM_EAST = CoordGrid(3039, 2647, 0)
        val PALM_NORTH_EAST = CoordGrid(3040, 2649, 0)
        val PLANT = CoordGrid(3054, 2656, 0)
        val WESTERN_BUSH = CoordGrid(3049, 2635, 0)
        val EASTERN_BUSH = CoordGrid(3057, 2640, 0)
    }
}
