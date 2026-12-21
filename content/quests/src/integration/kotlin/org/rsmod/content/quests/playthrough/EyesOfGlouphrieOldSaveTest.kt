package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.EYES_OF_GLOUPHRIE
import org.rsmod.content.quests.framework.QuestCompletionVarsScript
import org.rsmod.content.quests.grandtree.GrandTree
import org.rsmod.content.quests.grandtree.GrandTree.Companion.GRAND_TREE
import org.rsmod.map.CoordGrid

/**
 * The Eyes of Glouphrie moved to its spec (rsmod-backlog#1305): a save from before, at every stage the quest writes,
 * comes in by a login and takes its next step to the next stage. Every stage is loaded on its own (forceState, relog),
 * with what the player would carry there and the vars the hand-written quest had set by then. A save finished before
 * the move gets the crystal bridge at its next login.
 */
@Execution(ExecutionMode.SAME_THREAD)
class EyesOfGlouphrieOldSaveTest {
    @Test
    fun GameTestState.`an old save at every stage goes on to the next`() =
        runPlaythrough(
            playthrough(EYES_OF_GLOUPHRIE, EyesOfGlouphrie::class, GrandTree::class, QuestCompletionVarsScript::class) {
                completeOtherQuest(GRAND_TREE)
                setLevel("magic", 46)
                setLevel("construction", 5)

                load(0)
                talk(BRIMSTAIL_NPC, at = BRIMSTAIL, options = START)
                expectState(EyesOfGlouphrie.STARTED)

                load(EyesOfGlouphrie.STARTED)
                locOp("eyeglo_singing_bowl", "Inspect", near = BOWL, radius = 1, from = ACROSS_RIFT)
                locOp("eyeglo_gnome_machine_02_multiloc", "Unlock", near = MACHINE, radius = 1)
                expectState(EyesOfGlouphrie.LOOKED)

                load(EyesOfGlouphrie.LOOKED)
                talk(BRIMSTAIL_NPC, at = BRIMSTAIL, options = listOf("I've had a look in the other room now.", "Of course, I'd love to!"))
                expectState(EyesOfGlouphrie.HAZELMERE)

                // Before and in the middle of Hazelmere's story.
                for (stage in listOf(EyesOfGlouphrie.HAZELMERE, EyesOfGlouphrie.HAZELMERE_STORY)) {
                    load(stage)
                    talk("grandtree_hazelmere_multi", at = HAZELMERE)
                    expectState(EyesOfGlouphrie.TOLD)
                    expectCarrying("eyeglo_violet_pentagon")
                }

                load(EyesOfGlouphrie.TOLD)
                talk(BRIMSTAIL_NPC, at = BRIMSTAIL, options = listOf("I've visited Hazelmere, he told me all sorts of interesting things."))
                expectState(EyesOfGlouphrie.SABOTAGED)
                expectVarbit("eyeglo_machine_broken", EyesOfGlouphrie.MACHINE_BROKEN)

                load(EyesOfGlouphrie.SABOTAGED)
                talk(BRIMSTAIL_NPC, at = BRIMSTAIL, options = listOf("The machine is broken, I suspect sabotage...!"))
                expectState(EyesOfGlouphrie.SABOTAGE_TOLD)

                load(EyesOfGlouphrie.SABOTAGE_TOLD)
                locOp("eyeglo_gnome_machine_02_multiloc", "Repair", near = MACHINE, radius = 1)
                expectState(EyesOfGlouphrie.INSPECTED)

                load(EyesOfGlouphrie.INSPECTED)
                for (obj in listOf("eyeglo_magic_glue", "oak_logs", "maple_logs", "hammer", "poh_saw")) give(obj)
                locOp("eyeglo_gnome_machine_02_multiloc", "Repair", near = MACHINE, radius = 1)
                expectState(EyesOfGlouphrie.REPAIRED)
                expectVarbit("eyeglo_machine_broken", EyesOfGlouphrie.MACHINE_LOCKED)

                load(EyesOfGlouphrie.REPAIRED)
                talk(BRIMSTAIL_NPC, at = BRIMSTAIL, options = listOf("I think I've fixed the machine now!"))
                expectState(EyesOfGlouphrie.DISCS_GIVEN)
                expectCarrying("eyeglo_yellow_triangle")

                load(EyesOfGlouphrie.DISCS_GIVEN)
                give("eyeglo_yellow_triangle")
                locOp("eyeglo_gnome_machine_02_multiloc", "Unlock", near = MACHINE, radius = 1, options = listOf("Yellow triangle"))
                expectState(EyesOfGlouphrie.UNLOCKED)
                expectVarbit("eyeglo_machine_broken", EyesOfGlouphrie.MACHINE_FIXED)

                load(EyesOfGlouphrie.UNLOCKED)
                talk(BRIMSTAIL_NPC, at = BRIMSTAIL, options = listOf("I think Oaknock's machine is now unlocked, what do I do now?"))
                expectState(EyesOfGlouphrie.PANEL_TOLD)

                load(EyesOfGlouphrie.PANEL_TOLD)
                give("eyeglo_violet_circle")
                give("eyeglo_red_circle", 5)
                locOp("eyeglo_gnome_machine_02_multiloc", "Operate", near = MACHINE, radius = 1, options = listOf("Violet circle") + List(5) { "Red circle" })
                expectState(EyesOfGlouphrie.OPERATIONAL)
                expectVarbit("eyeglo_killed_eye_1", EyesOfGlouphrie.SPY_SHOWN)

                load(EyesOfGlouphrie.OPERATIONAL)
                talk(BRIMSTAIL_NPC, at = BRIMSTAIL, options = listOf("Phew! I've got that machine working now. What do I need to do now?"))
                expectState(EyesOfGlouphrie.BRIMSTAIL_WARNED)

                load(EyesOfGlouphrie.BRIMSTAIL_WARNED)
                talk(KING, at = KING_SPAWN)
                expectState(EyesOfGlouphrie.KING_TOLD)

                load(EyesOfGlouphrie.KING_TOLD)
                for ((i, at) in SPIES.withIndex()) kill("eyeglo_fluffie_${i + 1}", at = at)
                expectState(EyesOfGlouphrie.ALL_KILLED)

                load(EyesOfGlouphrie.ALL_KILLED)
                talk(KING, at = KING_SPAWN)
                expectComplete()
                expectCarrying("crystal_seed_old_small")
                expectVarbit("eyeglo_crystal_bridge", EyesOfGlouphrie.BRIDGE_BUILT)

                // Finished before the move: no bridge in the save, raised at the next login.
                load(EyesOfGlouphrie.COMPLETE)
                expectVarbit("eyeglo_crystal_bridge", EyesOfGlouphrie.BRIDGE_BUILT)
            }
        )

    /**
     * A save from before: the stage, and the vars the hand-written quest had set by then (it never set the crystal
     * bridge), then a login.
     */
    private fun PlaythroughBuilder.load(stage: Int) {
        forceState(stage)
        val seen = if (stage >= EyesOfGlouphrie.LOOKED) 1 else 0
        setVarbit("eyeglo_bowl_seen", seen)
        setVarbit("eyeglo_machine_seen", seen)
        val machine =
            when (stage) {
                in EyesOfGlouphrie.SABOTAGED until EyesOfGlouphrie.REPAIRED -> EyesOfGlouphrie.MACHINE_BROKEN
                in EyesOfGlouphrie.UNLOCKED..EyesOfGlouphrie.COMPLETE -> EyesOfGlouphrie.MACHINE_FIXED
                else -> EyesOfGlouphrie.MACHINE_LOCKED
            }
        setVarbit("eyeglo_machine_broken", machine)
        // The machine's numbers from Brimstail's discs on: pinned to values the test's discs reach (front panel 9,
        // control panel 7, 2 and 3), as the playthrough does.
        val targets = if (stage >= EyesOfGlouphrie.DISCS_GIVEN) listOf(9, 7, 2, 3) else listOf(0, 0, 0, 0)
        for ((i, value) in targets.withIndex()) setVarbit("eyeglo_coin_value_${i + 1}", value)
        val eyes =
            when {
                stage >= EyesOfGlouphrie.ALL_KILLED -> EyesOfGlouphrie.SPY_DEAD
                stage >= EyesOfGlouphrie.OPERATIONAL -> EyesOfGlouphrie.SPY_SHOWN
                else -> 0
            }
        for (i in 1..6) setVarbit("eyeglo_killed_eye_$i", eyes)
        setVarbit("eyeglo_crystal_bridge", 0)
        relogHere(restart = false)
        expectState(stage)
    }

    private companion object {
        const val BRIMSTAIL_NPC = "gnome_brimstail"
        const val KING = "grandtree_narnode_2ops"

        val START =
            listOf(
                "What's that cute creature wandering around?",
                "Yes, that sounds fascinating...",
                "Oh, yes I love a bit of History.",
                "Yes.",
            )

        val BRIMSTAIL = CoordGrid(2409, 9817, 0)
        val BOWL = CoordGrid(2388, 9813, 0)
        val ACROSS_RIFT = CoordGrid(2391, 9813, 0)
        val MACHINE = CoordGrid(2390, 9826, 0)
        val HAZELMERE = coords("1_41_48_54_14")
        val KING_SPAWN = coords("0_38_54_34_40")

        /** Quest Helper's spy tiles, eyeglo_fluffie_1..6 (as the playthrough). */
        val SPIES =
            listOf(
                CoordGrid(2407, 9820, 0),
                CoordGrid(2465, 3494, 0),
                CoordGrid(2466, 3496, 3),
                CoordGrid(2422, 3526, 0),
                CoordGrid(2461, 3388, 0),
                CoordGrid(2462, 3443, 0),
            )

        fun coords(packed: String): CoordGrid {
            val (level, mx, mz, lx, lz) = packed.split('_').map { it.toInt() }
            return CoordGrid(mx * 64 + lx, mz * 64 + lz, level)
        }
    }
}
