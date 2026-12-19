package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster.Companion.RFD_INTRO
import org.rsmod.content.quests.recipefordisaster.awowogei.RfdAwowogei
import org.rsmod.map.CoordGrid

/**
 * Recipe for Disaster: Another Cook's Quest, per the OSRS Wiki Quick guide: the Cook's four
 * ingredients (the dirty blast made from a fruit blast and ashes), the scroll, then through the
 * kitchen door into the dining room for the council's cutscene (main var 3), Aris, a frozen
 * council member's Inspect, the barrier back out and the Cook's "Recipe for Success".
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class AnotherCooksQuestPlaythroughTest {
    @Test
    fun GameTestState.`another cook's quest playthrough`() =
        runPlaythrough(
            playthrough(RFD_INTRO, RecipeForDisaster::class, CooksAssistant::class, RfdAwowogei::class) {
                completeOtherQuest(COOKS_ASSISTANT)
                setLevel("cooking", 10)
                introSteps {
                    // Monkey Madness I isn't needed for this part: without it, his own part refuses to start.
                    locOp("hundred_monkey_base", "Inspect", near = AWOWOGEI, radius = 1)
                    expectMessage("You need to complete Monkey Madness I to help King Awowogei.")
                    expectVarbit("hundred_ilm_quest", 0)
                }
            }
        )

    internal companion object {
        /** The whole part, with its prerequisites done; also played by RfdFullPlaythroughTest. */
        fun PlaythroughBuilder.introSteps(inTheRoom: PlaythroughBuilder.() -> Unit = {}) {
            talk(
                "cook",
                at = COOK,
                options =
                    listOf(
                        "Do you have any other quests for me?",
                        "Angry! It makes me angry!",
                        "What seems to be the problem?",
                        "Yes.",
                    ),
            )
            expectState(RecipeForDisaster.FETCHING)
            expectCarrying("coins", 100)
            // Bought / made elsewhere (Betty's, the Dragon Inn, a Pelters' stall, the Gnome
            // Stronghold): not this quest's content.
            for (item in listOf("eye_of_newt", "greenmans_ale", "rotten_tomato", "fruit_blast", "ashes")) give(item)
            // Without the dirty blast yet: the Cook says what's still missing.
            talk("cook", at = COOK, options = listOf("Okay then."))
            expectState(RecipeForDisaster.FETCHING)
            useOnHeld("ashes", "fruit_blast", expectDialogue = true)
            expectCarrying("hundred_fruit_blast")
            talk("cook", at = COOK)
            expectComplete()
            expectNotCarrying("hundred_fruit_blast")

            // "Enter the dining room": the council's cutscene, then the room in the time bubble.
            locOp("hundred_lumbridge_door", "Open", near = KITCHEN_DOOR, radius = 2, expectDialogue = true)
            expectVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
            expectNear(RecipeForDisaster.FROM_KITCHEN, radius = 3)
            // Six options: "Nothing thanks." is on the menu's second page.
            talk("hundred_aris", at = ARIS, options = listOf("More...", "Nothing thanks."))
            inTheRoom()
            locOp("hundred_portal_door1", "Pass-through", near = RecipeForDisaster.FROM_KITCHEN, radius = 2)
            expectNear(RecipeForDisaster.KITCHEN_SIDE, radius = 3)
            // The Cook outside the bubble remembers it all (the first time).
            talk("cook", at = COOK)
        }

        val COOK = coords("0_50_50_8_15")
        val KITCHEN_DOOR = CoordGrid(3207, 3217, 0)
        val ARIS = coords("0_29_83_9_5")
        val AWOWOGEI = CoordGrid(1865, 5319, 0)
    }
}
