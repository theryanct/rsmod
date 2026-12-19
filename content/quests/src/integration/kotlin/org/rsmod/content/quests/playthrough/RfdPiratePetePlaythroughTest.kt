package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.minigames.teamrewards.TeamRewardsScript
import org.rsmod.content.quests.playthrough.RfdPrerequisites.rfdPrerequisites
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.pirate.RfdPirate
import org.rsmod.content.quests.recipefordisaster.pirate.RfdPirate.Companion.RFD_PIRATE
import org.rsmod.map.CoordGrid

/**
 * Recipe for Disaster: Freeing Pirate Pete, per the OSRS Wiki walkthrough: Inspect Pete, ask the
 * Cook about each ingredient, Murphy's diving gear from a fishbowl, dive, pick kelp, Nung's task,
 * five rocks, five mudskipper hides from the cavern, the needle and three bronze wires, a crab from
 * the pen, back up the anchor, grind everything, the Cook's recipe, combine, cook on the range and
 * use the fishcake on Pete.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdPiratePetePlaythroughTest {
    @Test
    fun GameTestState.`freeing pirate pete playthrough`() =
        runPlaythrough(
            playthrough(RFD_PIRATE, RfdPirate::class, RecipeForDisaster::class, TeamRewardsScript::class) {
                // Recipe for Disaster needs it; from then on the Cook asks which quest to speak about.
                rfdPrerequisites()
                // Another Cook's Quest done and the council frozen (the dining room's cutscene).
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                setLevel("cooking", 31)

                standAt(DINING, teleport = true)
                locOp("hundred_pirate_base", "Inspect", near = PETE, radius = 1, expectDialogue = true)
                expectState(RfdPirate.PETE_INSPECTED)

                standAt(KITCHEN, teleport = true)
                talk(
                    "cook",
                    at = COOK,
                    options =
                        listOf(
                            "Speak about Freeing Pirate Pete",
                            "Protecting the Pirate",
                            "Where do I get Ground Cod?",
                            "Where do I get Ground Kelp?",
                            "Where do I get Ground Giant Crab Meat?",
                            "Where do I get Breadcrumbs?",
                            // Six options: the menu pages them, "Thanks!" is on the second page.
                            "More...",
                            "Thanks!",
                        ),
                )
                expectState(RfdPirate.COOK_TOLD)

                standAt(MURPHY_SIDE, teleport = true)
                // Murphy's menu (Transcript "Select an Option"): "Talk about something else." is his own
                // conversation (Transcript:Murphy) and leaves the quest where it was.
                talk(
                    "murphy",
                    at = MURPHY,
                    options = listOf("Talk about something else.", "Could I help?", "Actually, I think I'll leave it."),
                )
                expectHeard("Well hello my brave adventurer.")
                expectState(RfdPirate.COOK_TOLD)
                talk("murphy", at = MURPHY, options = listOf("Talk about Recipe for Disaster."))
                expectState(RfdPirate.MURPHY_TOLD)
                // Bought or blown elsewhere: not this quest's content.
                give("fishbowl_empty")
                talk("murphy", at = MURPHY, options = listOf("Talk about Recipe for Disaster.", "Not just yet."))
                expectState(RfdPirate.GEARED)
                wear("hundred_pirate_diving_helmet")
                wear("hundred_pirate_diving_backpack")
                talk("murphy", at = MURPHY, options = listOf("Talk about Recipe for Disaster.", "Yes, Let's go diving."))
                expectNear(RfdPirate.SEABED_ARRIVAL, radius = 2)

                locOp("kelp_pickingpoint", "Pick", near = KELP, radius = 2, expectDialogue = true)
                expectCarrying("hundred_pirate_kelp")
                talk("100_pirate_mogre_nung", at = NUNG)
                expectState(RfdPirate.NUNG_TASK)

                repeat(5) { pickUp("hundred_pirate_rock", near = ROCKS, radius = 4) }
                expectVarbit("hundred_pirate_rocks", 5)
                locOp(
                    "seabed2_cavewall_mudskipper_caveentrancel",
                    "Enter",
                    near = CAVE_ENTRANCE,
                    radius = 2,
                    expectDialogue = true,
                    from = RfdPirate.CAVE_OUTSIDE,
                )
                expectNear(RfdPirate.CAVE_INSIDE, radius = 1)
                for (at in MUDSKIPPERS) {
                    kill("hundred_pirate_giant_mudskipper", at = at)
                    pickUp("hundred_pirate_mudskipper_hide", near = at, radius = 2)
                }
                expectCarrying("hundred_pirate_mudskipper_hide", 5)
                locOp(
                    "seabed2_cavewall_mudskipper_caveexitl",
                    "Exit",
                    near = CAVE_EXIT,
                    radius = 2,
                    expectDialogue = true,
                    from = RfdPirate.CAVE_INSIDE,
                )
                expectNear(RfdPirate.CAVE_OUTSIDE, radius = 1)
                talk("100_pirate_mogre_nung", at = NUNG)
                expectState(RfdPirate.HIDES_DONE)
                expectNotCarrying("hundred_pirate_mudskipper_hide")
                give("needle")
                give("bronzecraftwire", 3)
                talk("100_pirate_mogre_nung", at = NUNG)
                expectState(RfdPirate.PEN_OPEN)

                locOp("pen_wall_doorl", "Open", near = PEN_DOOR, radius = 2, expectDialogue = true, from = RfdPirate.PEN_OUTSIDE)
                expectNear(RfdPirate.PEN_INSIDE, radius = 1)
                kill("hundred_pirate_giant_crab", at = CRAB)
                pickUp("hundred_pirate_giant_crab_meat", near = CRAB, radius = 2)
                locOp("pen_wall_doorl", "Open", near = PEN_DOOR, radius = 2, expectDialogue = true, from = RfdPirate.PEN_INSIDE)
                expectNear(RfdPirate.PEN_OUTSIDE, radius = 1)
                locOp("anchor_middle", "Climb", near = ANCHOR, radius = 2, expectDialogue = true)
                expectNear(RfdPirate.PORT_KHAZARD, radius = 2)
                expectVarbit("hundred_pirate_rocks", 0)

                // Bought elsewhere: the cod, bread and tools.
                for (item in listOf("pestle_and_mortar", "knife", "raw_cod", "bread")) give(item)
                useOnHeld("pestle_and_mortar", "raw_cod", expectDialogue = true)
                useOnHeld("pestle_and_mortar", "hundred_pirate_kelp", expectDialogue = true)
                useOnHeld("pestle_and_mortar", "hundred_pirate_giant_crab_meat", expectDialogue = true)
                useOnHeld("knife", "bread", expectDialogue = true)
                expectCarrying("hundred_pirate_ground_cod")
                expectCarrying("hundred_pirate_ground_kelp")
                expectCarrying("hundred_pirate_ground_giant_crab_meat")
                expectCarrying("hundred_pirate_breadcrumbs")

                standAt(KITCHEN, teleport = true)
                talk("cook", at = COOK, options = listOf("Speak about Freeing Pirate Pete", "Protecting the Pirate"))
                expectState(RfdPirate.RECIPE_KNOWN)
                useOnHeld("hundred_pirate_ground_cod", "hundred_pirate_ground_kelp", expectDialogue = true)
                expectCarrying("hundred_pirate_raw_fishcake")
                useOnLoc("hundred_pirate_raw_fishcake", "cooksquestrange", near = RANGE, radius = 2, expectDialogue = true)
                expectCarrying("hundred_pirate_fishcake")
                expectState(RfdPirate.RECIPE_KNOWN)

                standAt(DINING, teleport = true)
                useOnLoc("hundred_pirate_fishcake", "hundred_pirate_base", near = PETE, radius = 1, expectDialogue = true)
                expectComplete()
                expectNotCarrying("hundred_pirate_fishcake")
            }
        )

    @Test
    fun GameTestState.`murphy helps once the cook has found the recipe, whatever was asked`() =
        runPlaythrough(
            playthrough(RFD_PIRATE, RfdPirate::class, RecipeForDisaster::class) {
                rfdPrerequisites()
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                forceState(RfdPirate.PETE_INSPECTED)
                standAt(KITCHEN, teleport = true)
                talk(
                    "cook",
                    at = COOK,
                    options = listOf("Speak about Freeing Pirate Pete", "Protecting the Pirate", "More...", "Thanks!"),
                )
                expectState(RfdPirate.COOK_TOLD)
                expectVarbit("hundred_pirate_meat_intro", 0)
                standAt(MURPHY_SIDE, teleport = true)
                talk("murphy", at = MURPHY, options = listOf("Talk about Recipe for Disaster."))
                expectState(RfdPirate.MURPHY_TOLD)
            }
        )

    @Test
    fun GameTestState.`the cook's kelp answer covers the crab too`() =
        runPlaythrough(
            playthrough(RFD_PIRATE, RfdPirate::class, RecipeForDisaster::class) {
                rfdPrerequisites()
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                forceState(RfdPirate.PETE_INSPECTED)
                standAt(KITCHEN, teleport = true)
                talk(
                    "cook",
                    at = COOK,
                    options =
                        listOf(
                            "Speak about Freeing Pirate Pete",
                            "Protecting the Pirate",
                            "Where do I get Ground Cod?",
                            "Where do I get Ground Kelp?",
                            "Where do I get Breadcrumbs?",
                            "More...",
                            "Thanks!",
                        ),
                )
                expectState(RfdPirate.COOK_TOLD)
                for (intro in listOf("cod", "kelp", "meat", "crumb")) expectVarbit("hundred_pirate_${intro}_intro", 1)
            }
        )

    @Test
    fun GameTestState.`nung keeps count of all five hides when his speech is closed`() =
        runPlaythrough(
            playthrough(RFD_PIRATE, RfdPirate::class, RecipeForDisaster::class) {
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                forceState(RfdPirate.NUNG_TASK)
                standAt(RfdPirate.SEABED_ARRIVAL, teleport = true)
                give("hundred_pirate_mudskipper_hide", 5)
                talk("100_pirate_mogre_nung", at = NUNG, closeAt = CloseAt.AfterPages(0))
                expectState(RfdPirate.HIDES_DONE)
                expectNotCarrying("hundred_pirate_mudskipper_hide")
            }
        )

    private companion object {
        val PETE = CoordGrid(1862, 5323, 0)
        val DINING = CoordGrid(1863, 5322, 0)
        val KITCHEN = CoordGrid(3209, 3214, 0)
        val COOK = coords("0_50_50_8_15")
        val RANGE = CoordGrid(3212, 3215, 0)
        val MURPHY = coords("0_41_49_43_27")
        val MURPHY_SIDE = CoordGrid(2667, 3162, 0)
        val KELP = CoordGrid(2965, 9490, 1)
        val NUNG = coords("1_46_148_31_40")
        val ROCKS = CoordGrid(2951, 9511, 1)
        val CAVE_ENTRANCE = CoordGrid(2949, 9516, 1)
        val CAVE_EXIT = CoordGrid(2949, 9519, 1)
        val MUDSKIPPERS =
            listOf(
                CoordGrid(2948, 9522, 1),
                CoordGrid(2949, 9525, 1),
                CoordGrid(2951, 9522, 1),
                CoordGrid(2952, 9525, 1),
                CoordGrid(2953, 9523, 1),
            )
        val PEN_DOOR = CoordGrid(2974, 9514, 1)
        val CRAB = CoordGrid(2975, 9518, 1)
        val ANCHOR = CoordGrid(2963, 9477, 1)
    }
}
