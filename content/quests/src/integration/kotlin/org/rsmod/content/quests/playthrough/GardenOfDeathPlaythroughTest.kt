package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.gardenofdeath.GardenOfDeath
import org.rsmod.content.quests.gardenofdeath.GardenOfDeath.Companion.G1_DONE
import org.rsmod.content.quests.gardenofdeath.GardenOfDeath.Companion.G2_DONE
import org.rsmod.content.quests.gardenofdeath.GardenOfDeath.Companion.G3_DONE
import org.rsmod.content.quests.gardenofdeath.GardenOfDeath.Companion.G4_DONE
import org.rsmod.content.quests.gardenofdeath.GardenOfDeath.Companion.GARDEN_OF_DEATH
import org.rsmod.map.CoordGrid

/**
 * The Garden of Death, one step per OSRS Wiki Quick guide step: the tent, the journal, the four
 * holes and their stone tablets, the vines, the warning note.
 *
 * Each garden's words are found (carvings, chest and vase labels, the compass), inspected and
 * typed into the translations note's "Attempt translation" string input, 0 to complete in one
 * test. The Lake Molch boaty is skipped (the runner teleports to each hole).
 */
@Execution(ExecutionMode.SAME_THREAD)
class GardenOfDeathPlaythroughTest {
    @Test
    fun GameTestState.`garden of death playthrough`() =
        runPlaythrough(
            playthrough(GARDEN_OF_DEATH, GardenOfDeath::class) {
                campsite()
                molchIsland()
                xericsShrine()
                ruinsOfMorra()
            }
        )

    /** Declining the tent's start prompt leaves the quest unstarted and no journal. */
    @Test
    fun GameTestState.`garden of death declined start`() =
        runPlaythrough(
            playthrough(GARDEN_OF_DEATH, GardenOfDeath::class) {
                setLevel("farming", 20)
                locOp("tgod_tent", "Search", near = TENT, options = listOf("No."), expectDialogue = true)
                expectState(0)
                expectNotCarrying("tgod_journal")
            }
        )

    /** State 0 -> 15: the campsite and the first garden. */
    /** Reads the translations note and types each of [words] ("Attempt translation." then Yes / No). */
    private fun PlaythroughBuilder.translate(vararg words: String) {
        val answers = mutableListOf("Attempt translation.")
        words.forEachIndexed { i, w -> answers += "\$$w"; answers += if (i == words.lastIndex) "No." else "Yes." }
        heldOp("tgod_translations", "Read", options = answers, expectDialogue = true)
    }

    private fun PlaythroughBuilder.campsite() {
        // Requirement: 20 Farming.
        setLevel("farming", 20)
        // Search the tent for Kasonde's journal.
        locOp("tgod_tent", "Search", near = TENT, options = listOf("Yes."), expectDialogue = true)
        expectState(GardenOfDeath.STARTED)
        expectCarrying("tgod_journal")
        // Read the journal.
        heldOp("tgod_journal", "Read", expectDialogue = true)
        expectState(GardenOfDeath.JOURNAL)
        // Search the camping equipment for secateurs.
        locOp("tgod_camping_equipment", "Search", near = EQUIPMENT, expectDialogue = true)
        expectCarrying("secateurs")
        expectState(GardenOfDeath.JOURNAL)
        // Climb down the nearby hole.
        locOp("tgod_garden_1_entry", "Climb-down", near = HOLE_1)
        expectState(GardenOfDeath.JOURNAL)
        // Search the stone table for the first tablet.
        locOp(
            "tgod_garden_1_tablet_table",
            "Search",
            near = GARDEN_1,
            radius = GARDEN_RADIUS,
            expectDialogue = true,
        )
        expectState(GardenOfDeath.TABLET1)
        expectCarrying("tgod_tablet_1")
        // Read the tablet and take the note: the word translations scroll.
        heldOp("tgod_tablet_1", "Read", options = listOf("Yes."), expectDialogue = true)
        expectState(GardenOfDeath.G1_OPEN)
        expectCarrying("tgod_translations")
        // The garden's words: search for the carvings and labels, inspect each carving, then
        // type every word's translation (the translations note's string input).
        locOp("tgod_garden_1_lake_map_table", "Search", near = GARDEN_1, radius = GARDEN_RADIUS, expectDialogue = true)
        locOp("tgod_garden_1_plant_diagram_table", "Search", near = GARDEN_1, radius = GARDEN_RADIUS, expectDialogue = true)
        locOp("tgod_garden_1_hourglass_chest", "Search", near = GARDEN_1, radius = GARDEN_RADIUS, expectDialogue = true)
        heldOp("tgod_garden_1_lake_map", "Inspect")
        heldOp("tgod_garden_1_plant_diagram", "Inspect")
        translate("island", "water", "time", "vessel", "garden", "north")
        expectState(G1_DONE)
        // Climb up the rope.
        locOp("tgod_garden_1_exit", "Climb-up", near = GARDEN_1, radius = GARDEN_RADIUS)
        expectState(G1_DONE)
    }

    /** State 15 -> 29: the Molch Island hole, the vines and the second tablet. */
    private fun PlaythroughBuilder.molchIsland() {
        // Enter the hole on Molch Island (shown from state 15).
        locOp("tgod_garden_2_entry", ENTER, near = HOLE_2)
        expectState(G1_DONE)
        // Inspect the vines for a dirty note.
        locOp("tgod_vines", "Inspect|Search", near = VINES, expectDialogue = true)
        expectState(GardenOfDeath.VINE_NOTE)
        expectCarrying("tgod_vine_note")
        // Cut the vines with the secateurs.
        locOp("tgod_vines", "Cut|Chop", near = VINES, expectDialogue = true)
        expectState(GardenOfDeath.VINES_CUT)
        // The second stone tablet.
        locOp(
            "tgod_garden_2_tablet_table",
            "Search",
            near = GARDEN_2,
            radius = GARDEN_RADIUS,
            expectDialogue = true,
        )
        expectState(GardenOfDeath.TABLET2)
        expectCarrying("tgod_tablet_2")
        heldOp("tgod_tablet_2", "Read", expectDialogue = true)
        expectState(GardenOfDeath.G2_OPEN)
        // The garden's words: search for the carvings and labels, inspect each carving, then
        // type every word's translation (the translations note's string input).
        locOp("tgod_garden_2_forest_map_table", "Search", near = GARDEN_2, radius = GARDEN_RADIUS, expectDialogue = true)
        locOp("tgod_garden_2_poison_diagram_vase", "Search", near = GARDEN_2, radius = GARDEN_RADIUS, expectDialogue = true)
        locOp("tgod_garden_2_rune_diagram_rubble", "Search", near = GARDEN_2, radius = GARDEN_RADIUS, expectDialogue = true)
        locOp("tgod_garden_2_compost_vase", "Search", near = GARDEN_2, radius = GARDEN_RADIUS, expectDialogue = true)
        locOp("tgod_garden_2_rune_chest", "Search", near = GARDEN_2, radius = GARDEN_RADIUS, expectDialogue = true)
        locOp("tgod_garden_2_poison_chest", "Search", near = GARDEN_2, radius = GARDEN_RADIUS, expectDialogue = true)
        heldOp("tgod_garden_2_forest_map", "Inspect")
        heldOp("tgod_garden_2_poison_diagram", "Inspect")
        heldOp("tgod_garden_2_rune_diagram", "Inspect")
        translate("west", "poison", "animal", "body", "food", "earth", "air", "fire")
        expectState(G2_DONE)
        locOp("tgod_garden_2_exit", "Climb-up", near = GARDEN_2, radius = GARDEN_RADIUS)
        expectState(G2_DONE)
    }

    /** State 29 -> 39: Xeric's Shrine and the third tablet. */
    private fun PlaythroughBuilder.xericsShrine() {
        locOp("tgod_garden_3_entry", ENTER, near = HOLE_3)
        expectState(G2_DONE)
        locOp(
            "tgod_garden_3_tablet_table",
            "Search",
            near = GARDEN_3,
            radius = GARDEN_RADIUS,
            expectDialogue = true,
        )
        expectState(GardenOfDeath.TABLET3)
        expectCarrying("tgod_tablet_3")
        heldOp("tgod_tablet_3", "Read", expectDialogue = true)
        expectState(GardenOfDeath.G3_OPEN)
        // The garden's words: search for the carvings and labels, inspect each carving, then
        // type every word's translation (the translations note's string input).
        locOp("tgod_garden_3_bucket_diagram_table", "Search", near = GARDEN_3, radius = GARDEN_RADIUS, expectDialogue = true)
        locOp("tgod_garden_3_carving_diagram_table", "Search", near = GARDEN_3, radius = GARDEN_RADIUS, expectDialogue = true)
        locOp("tgod_garden_3_package_diagram_vase", "Search", near = GARDEN_3, radius = GARDEN_RADIUS, expectDialogue = true)
        locOp("tgod_garden_3_transfer_diagram_mushroom", "Search", near = GARDEN_3, radius = GARDEN_RADIUS, expectDialogue = true)
        locOp("tgod_garden_3_compass_chest", "Search", near = GARDEN_3, radius = GARDEN_RADIUS, expectDialogue = true)
        heldOp("tgod_garden_3_bucket_diagram", "Inspect")
        heldOp("tgod_garden_3_carving_diagram", "Inspect")
        heldOp("tgod_garden_3_package_diagram", "Inspect")
        heldOp("tgod_garden_3_transfer_diagram", "Inspect")
        heldOp("tgod_garden_3_compass", "Inspect", expectDialogue = true)
        translate("make", "yes", "no", "move", "arrive", "east", "south")
        expectState(G3_DONE)
        locOp("tgod_garden_3_exit", "Climb-up", near = GARDEN_3, radius = GARDEN_RADIUS)
        expectState(G3_DONE)
    }

    /** State 39 -> 56: the Ruins of Morra, the last tablet and the warning note. */
    private fun PlaythroughBuilder.ruinsOfMorra() {
        locOp("tgod_garden_4_entry", ENTER, near = HOLE_4)
        expectState(G3_DONE)
        locOp(
            "tgod_garden_4_tablet_table",
            "Search",
            near = GARDEN_4,
            radius = GARDEN_RADIUS,
            expectDialogue = true,
        )
        expectState(GardenOfDeath.TABLET4)
        expectCarrying("tgod_tablet_4")
        heldOp("tgod_tablet_4", "Read", expectDialogue = true)
        expectState(GardenOfDeath.G4_NOTE)
        // The Wiki walkthrough's third dirty note (the rubble opens the garden's other finds).
        locOp(
            "tgod_garden_4_note_rubble",
            "Search",
            near = GARDEN_4,
            radius = GARDEN_RADIUS,
            expectDialogue = true,
        )
        expectState(GardenOfDeath.G4_OPEN)
        expectCarrying("tgod_strangle_note")
        // The garden's words: search for the carvings and labels, inspect each carving, then
        // type every word's translation (the translations note's string input).
        locOp("tgod_garden_4_creature_diagram_table", "Search", near = GARDEN_4, radius = GARDEN_RADIUS, expectDialogue = true)
        locOp("tgod_garden_4_recycling_diagram_table", "Search", near = GARDEN_4, radius = GARDEN_RADIUS, expectDialogue = true)
        locOp("tgod_garden_4_light_diagram_chest", "Search", near = GARDEN_4, radius = GARDEN_RADIUS, expectDialogue = true)
        locOp("tgod_garden_4_rune_diagram_vase", "Search", near = GARDEN_4, radius = GARDEN_RADIUS, expectDialogue = true)
        locOp("tgod_garden_4_delivery_diagram_rubble", "Search", near = GARDEN_4, radius = GARDEN_RADIUS, expectDialogue = true)
        locOp("tgod_garden_4_teleport_chest", "Search", near = GARDEN_4, radius = GARDEN_RADIUS, expectDialogue = true)
        heldOp("tgod_garden_4_creature_diagram", "Inspect")
        heldOp("tgod_garden_4_recycling_diagram", "Inspect")
        heldOp("tgod_garden_4_light_diagram", "Inspect")
        heldOp("tgod_garden_4_rune_diagram", "Inspect")
        heldOp("tgod_garden_4_delivery_diagram", "Inspect")
        translate("few", "big", "sun", "moon", "life", "mind", "home")
        expectState(G4_DONE)
        // Read the tablet again: take the warning note.
        heldOp("tgod_tablet_4", "Read", options = listOf("Yes."), expectDialogue = true)
        expectState(GardenOfDeath.WARNING)
        expectCarrying("tgod_final_note")
        // Read the warning note: quest complete.
        heldOp("tgod_final_note", "Read", expectDialogue = true)
        expectComplete()
    }

    private companion object {
        /** The later holes are multilocs on `tgod`; Climb-down is the shown label. */
        const val ENTER = "Climb-down|Enter|Climb"
        /** The tablet tables sit up the garden's stairs, away from the exit rope. */
        const val GARDEN_RADIUS = 30

        // Wiki infobox map pins (Tent, Camping Equipment, Hole, Vines: The Garden of Death).
        val TENT = CoordGrid(1313, 3471, 0)
        val EQUIPMENT = CoordGrid(1312, 3470, 0)
        val HOLE_1 = CoordGrid(1308, 3468, 0)
        val VINES = CoordGrid(1375, 10024, 0)

        // The quest's surface arrival tiles next to each later hole (GardenOfDeath.kt).
        val HOLE_2 = CoordGrid(1364, 3639, 0)
        val HOLE_3 = CoordGrid(1314, 3619, 0)
        val HOLE_4 = CoordGrid(1450, 3509, 0)

        // The quest's arrival tiles beside each garden's exit rope (GardenOfDeath.kt).
        val GARDEN_1 = CoordGrid(1309, 9869, 0)
        val GARDEN_2 = CoordGrid(1374, 10031, 0)
        val GARDEN_3 = CoordGrid(1294, 10031, 0)
        val GARDEN_4 = CoordGrid(1455, 9823, 0)
    }
}
