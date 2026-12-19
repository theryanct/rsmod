package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.goblindiplomacy.GoblinDiplomacy.Companion.GOBLIN_DIPLOMACY
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.goblins.RfdGoblins
import org.rsmod.content.quests.recipefordisaster.goblins.RfdGoblins.Companion.RFD_GOBLINS
import org.rsmod.map.CoordGrid

/**
 * Recipe for Disaster: Freeing the Goblin generals, per the OSRS Wiki walkthrough: Inspect the
 * frozen generals, ask Mudknuckles under Goblin Village for help, bring him charcoal (the
 * explosion), hear the generals' wishes from the charred cook, make dyed orange slices, spicy
 * maggots and soggy bread, trade them for the slop of compromise and feed it to the generals.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdGoblinGeneralsPlaythroughTest {
    @Test
    fun GameTestState.`freeing the goblin generals playthrough`() =
        runPlaythrough(
            playthrough(RFD_GOBLINS, RfdGoblins::class, RecipeForDisaster::class) {
                completeOtherQuest(GOBLIN_DIPLOMACY)
                // Another Cook's Quest done and the council frozen (the dining room's cutscene).
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)

                standAt(DINING, teleport = true)
                locOp("hundred_goblin1_base", "Inspect", near = BENTNOZE, radius = 1, expectDialogue = true)
                expectState(RfdGoblins.GOB_INSPECTED)

                standAt(COOK_SIDE, teleport = true)
                talk(
                    "goblin_cook",
                    at = COOK,
                    options = listOf("I need your help...", "What do you need? Maybe I can get it for you."),
                )
                expectState(RfdGoblins.GOB_CHARCOAL)
                // Bought on Karamja or cut from burnt trees: not this quest's content.
                give("charcoal")
                talk("goblin_cook", at = COOK, options = listOf("I've got the charcoal you were after."))
                expectState(RfdGoblins.GOB_EXPLODED)
                expectNotCarrying("charcoal")

                standAt(CHARRED_SIDE, teleport = true)
                talk("goblin_cook_charred", at = CHARRED, options = listOf("I need your help..."))
                expectState(RfdGoblins.GOB_TOLD)
                for (item in listOf("orange_slices", "bluedye", "spicespot", "fishing_bait", "bucket_water", "bread")) {
                    give(item)
                }
                useOnHeld("bluedye", "orange_slices")
                useOnHeld("spicespot", "fishing_bait")
                useOnHeld("bucket_water", "bread")
                expectCarrying("100goblin_dyed_oranges")
                expectCarrying("100goblin_spicey_maggots")
                expectCarrying("100goblin_soggy_bread")
                talk("goblin_cook_charred", at = CHARRED, options = listOf("I've got the ingredients we need..."))
                expectState(RfdGoblins.GOB_SLOP)
                expectCarrying("100goblin_compromise_mush")

                standAt(DINING, teleport = true)
                useOnLoc(
                    "100goblin_compromise_mush",
                    "hundred_goblin2_base",
                    near = WARTFACE,
                    radius = 1,
                    expectDialogue = true,
                )
                expectComplete()
                expectNotCarrying("100goblin_compromise_mush")
            }
        )

    @Test
    fun GameTestState.`the goblin cook gives no slop outside the quest`() =
        runPlaythrough(
            playthrough(RFD_GOBLINS, RfdGoblins::class, RecipeForDisaster::class) {
                standAt(COOK_SIDE, teleport = true)
                give("charcoal")
                useOnNpc("charcoal", "goblin_cook", at = COOK, expectDialogue = false)
                expectMessage("Nothing interesting happens.")
                expectCarrying("charcoal")
                expectNotCarrying("100goblin_compromise_mush")
                expectState(0)
            }
        )

    private companion object {
        val BENTNOZE = CoordGrid(1862, 5325, 0)
        val WARTFACE = CoordGrid(1862, 5327, 0)
        /** Where the hall doors land you: both generals are in reach on foot (strict walks it). */
        val DINING = RecipeForDisaster.FROM_HALL
        val COOK = coords("0_46_154_38_53")
        val COOK_SIDE = CoordGrid(2981, 9908, 0)
        val CHARRED = coords("0_46_154_36_15")
        val CHARRED_SIDE = CoordGrid(2981, 9870, 0)
    }
}
