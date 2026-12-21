package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.EYES_OF_GLOUPHRIE
import org.rsmod.content.quests.grandtree.GrandTree
import org.rsmod.content.quests.grandtree.GrandTree.Companion.GRAND_TREE
import org.rsmod.content.quests.icthlarinslittlehelper.IcthlarinsLittleHelper
import org.rsmod.map.CoordGrid

/**
 * The Eyes of Glouphrie, one step per OSRS Wiki quick guide step: Brimstail, the bowl and the
 * machine, Hazelmere's mind-speech story (46 Magic), the sabotage, magic glue (a knife and a bucket
 * on the tree north of the cave, the mud rune ground and mixed in), the repair, Brimstail's discs,
 * the front panel, the exchanger, the control panel, the six spies and King Narnode. The machine's
 * numbers are random per player: the test pins them (eyeglo_coin_value_1..4) to values the discs in
 * hand reach, as the Wiki says any set is solvable through the exchanger.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class EyesOfGlouphriePlaythroughTest {
    @Test
    fun GameTestState.`eyes of glouphrie playthrough`() =
        runPlaythrough(
            playthrough(EYES_OF_GLOUPHRIE, EyesOfGlouphrie::class, GrandTree::class, IcthlarinsLittleHelper::class) {
                completeOtherQuest(GRAND_TREE)
                setLevel("magic", 46)
                setLevel("construction", 5)
                talk(
                    BRIMSTAIL_NPC,
                    at = BRIMSTAIL,
                    options =
                        listOf(
                            "What's that cute creature wandering around?",
                            "Yes, that sounds fascinating...",
                            "Oh, yes I love a bit of History.",
                            "Yes.",
                        ),
                )
                expectState(EyesOfGlouphrie.STARTED)

                // Look around the next room: the singing bowl, then Oaknock's machine.
                locOp("eyeglo_singing_bowl", "Inspect", near = BOWL, radius = 1, from = ACROSS_RIFT)
                expectVarbit("eyeglo_bowl_seen", 1)
                locOp("eyeglo_gnome_machine_02_multiloc", "Unlock", near = MACHINE, radius = 1)
                expectState(EyesOfGlouphrie.LOOKED)
                talk(BRIMSTAIL_NPC, at = BRIMSTAIL, options = listOf("I've had a look in the other room now.", "Of course, I'd love to!"))
                expectState(EyesOfGlouphrie.HAZELMERE)

                talk("grandtree_hazelmere_multi", at = HAZELMERE)
                expectState(EyesOfGlouphrie.TOLD)
                expectCarrying("eyeglo_violet_pentagon")

                // The sabotage.
                talk(BRIMSTAIL_NPC, at = BRIMSTAIL, options = listOf("I've visited Hazelmere, he told me all sorts of interesting things."))
                expectState(EyesOfGlouphrie.SABOTAGED)
                expectVarbit("eyeglo_machine_broken", EyesOfGlouphrie.MACHINE_BROKEN)
                talk(BRIMSTAIL_NPC, at = BRIMSTAIL, options = listOf("The machine is broken, I suspect sabotage...!"))
                expectState(EyesOfGlouphrie.SABOTAGE_TOLD)
                locOp("eyeglo_gnome_machine_02_multiloc", "Repair", near = MACHINE, radius = 1)
                expectState(EyesOfGlouphrie.INSPECTED)

                // Magic glue and the repair.
                give("knife")
                give("bucket_empty")
                give("mudrune")
                give("pestle_and_mortar")
                give("oak_logs")
                give("maple_logs")
                give("hammer")
                give("poh_saw")
                useOnLoc("knife", "tree", near = SAP_TREE, radius = 1, expectDialogue = true)
                expectCarrying("ics_little_sap_bucket")
                useOnHeld("pestle_and_mortar", "mudrune")
                expectCarrying("eyeglo_ground_mud_runes")
                useOnHeld("eyeglo_ground_mud_runes", "ics_little_sap_bucket")
                expectCarrying("eyeglo_magic_glue")
                locOp("eyeglo_gnome_machine_02_multiloc", "Repair", near = MACHINE, radius = 1)
                expectState(EyesOfGlouphrie.REPAIRED)
                expectVarbit("eyeglo_machine_broken", EyesOfGlouphrie.MACHINE_LOCKED)
                expectNotCarrying("eyeglo_magic_glue")

                talk(BRIMSTAIL_NPC, at = BRIMSTAIL, options = listOf("I think I've fixed the machine now!"))
                expectState(EyesOfGlouphrie.DISCS_GIVEN)
                expectCarrying("eyeglo_red_square")
                expectCarrying("eyeglo_yellow_triangle")

                // Pin the random numbers: front panel 9 (the yellow triangle, 3 x 3); control panel
                // 7 (one violet circle), 2 (two red circles) and 3 (three red circles).
                setVarbit("eyeglo_coin_value_1", 9)
                setVarbit("eyeglo_coin_value_2", 7)
                setVarbit("eyeglo_coin_value_3", 2)
                setVarbit("eyeglo_coin_value_4", 3)
                locOp("eyeglo_gnome_machine_02_multiloc", "Unlock", near = MACHINE, radius = 1, options = listOf("Yellow triangle"))
                expectState(EyesOfGlouphrie.UNLOCKED)
                expectVarbit("eyeglo_machine_broken", EyesOfGlouphrie.MACHINE_FIXED)
                expectCarrying("eyeglo_yellow_triangle")
                talk(BRIMSTAIL_NPC, at = BRIMSTAIL, options = listOf("I think Oaknock's machine is now unlocked, what do I do now?"))
                expectState(EyesOfGlouphrie.PANEL_TOLD)

                // The exchanger: the red square and the yellow triangle (13 points) for six red
                // circles and the rest (7) as a violet circle.
                locOp(
                    "eyeglo_change_machine_multiloc",
                    "Use",
                    near = EXCHANGER,
                    radius = 1,
                    options = listOf("Red square", "Yellow triangle", "Exchange") + List(6) { "Red circle" } + "Fill the rest",
                )
                expectCarrying("eyeglo_red_circle", 6)
                expectCarrying("eyeglo_violet_circle")
                expectNotCarrying("eyeglo_red_square")

                locOp("eyeglo_gnome_machine_02_multiloc", "Operate", near = MACHINE, radius = 1, options = listOf("Violet circle") + List(5) { "Red circle" })
                expectState(EyesOfGlouphrie.OPERATIONAL)
                expectVarbit("eyeglo_killed_eye_1", EyesOfGlouphrie.SPY_SHOWN)
                expectNotCarrying("eyeglo_violet_circle")

                talk(BRIMSTAIL_NPC, at = BRIMSTAIL, options = listOf("Phew! I've got that machine working now. What do I need to do now?"))
                expectState(EyesOfGlouphrie.BRIMSTAIL_WARNED)
                talk(KING, at = KING_SPAWN)
                expectState(EyesOfGlouphrie.KING_TOLD)

                for ((i, at) in SPIES.withIndex()) {
                    kill("eyeglo_fluffie_${i + 1}", at = at)
                    expectVarbit("eyeglo_killed_eye_${i + 1}", EyesOfGlouphrie.SPY_DEAD)
                }
                expectState(EyesOfGlouphrie.ALL_KILLED)

                talk(KING, at = KING_SPAWN)
                expectComplete()
                expectCarrying("crystal_seed_old_small")

                // The crystal bridge has appeared (eyeglo_crystal_bridge, set on completion): over it to the bowl's island.
                expectVarbit("eyeglo_crystal_bridge", EyesOfGlouphrie.BRIDGE_BUILT)
                locOp("eyeglo_brimstails_bridge_multiloc_north", "Walk-across", near = BRIDGE_NORTH, radius = 0)
                expectNear(ISLAND_END, radius = 0)
                // Western Provinces Medium: the seed on the singing bowl.
                locOp("eyeglo_singing_bowl", "Sing-crystal", near = BOWL, radius = 1)
                expectCarrying("eyeglo_crystal_saw")
                expectNotCarrying("crystal_seed_old_small")
            }
        )

    /** Hazelmere's story needs 46 Magic (Wiki requirement; his "puny human mind" line below it). */
    @Test
    fun GameTestState.`hazelmere needs 46 magic`() =
        runPlaythrough(
            playthrough(EYES_OF_GLOUPHRIE, EyesOfGlouphrie::class, GrandTree::class) {
                completeOtherQuest(GRAND_TREE)
                questGates(true)
                setLevel("magic", 45)
                forceState(EyesOfGlouphrie.HAZELMERE)
                talk("grandtree_hazelmere_multi", at = HAZELMERE)
                expectState(EyesOfGlouphrie.HAZELMERE)
                expectNotCarrying("eyeglo_violet_pentagon")
            }
        )

    private companion object {
        const val BRIMSTAIL_NPC = "gnome_brimstail"
        const val KING = "grandtree_narnode_2ops"

        /** Brimstail's spawn (world-spawns 0_37_153_41_25). */
        val BRIMSTAIL = CoordGrid(2409, 9817, 0)
        val BOWL = CoordGrid(2388, 9813, 0)
        /** The cave floor east of the rift: as near to the bowl as a player gets during the quest. */
        val ACROSS_RIFT = CoordGrid(2391, 9813, 0)
        val MACHINE = CoordGrid(2390, 9826, 0)
        /** The crystal bridge's north piece (map loc), and the island's tile at its south end. */
        val BRIDGE_NORTH = CoordGrid(2388, 9816, 0)
        val ISLAND_END = CoordGrid(2388, 9814, 0)
        val EXCHANGER = CoordGrid(2391, 9826, 0)
        val HAZELMERE = coords("1_41_48_54_14")
        val KING_SPAWN = coords("0_38_54_34_40")

        /** A regular tree north of Brimstail's cave (Wiki: "a tree just north ... between two Oak trees"). */
        val SAP_TREE = CoordGrid(2397, 3425, 0)

        /** Quest Helper's spy tiles, eyeglo_fluffie_1..6 (spy 1 one tile off: QH's is inside a loc). */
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
