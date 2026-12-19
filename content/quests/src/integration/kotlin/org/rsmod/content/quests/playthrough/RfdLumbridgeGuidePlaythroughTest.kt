package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.bigchompy.BigChompy.Companion.BIG_CHOMPY
import org.rsmod.content.quests.biohazard.Biohazard.Companion.BIOHAZARD
import org.rsmod.content.quests.demonslayer.DemonSlayer.Companion.DEMON_SLAYER
import org.rsmod.content.quests.murdermystery.MurderMystery.Companion.MURDER_MYSTERY
import org.rsmod.content.quests.naturespirit.NatureSpirit.Companion.NATURE_SPIRIT
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.guide.RfdGuide
import org.rsmod.content.quests.recipefordisaster.guide.RfdGuide.Companion.RFD_GUIDE
import org.rsmod.content.quests.witchshouse.WitchsHouse.Companion.WITCHS_HOUSE
import org.rsmod.map.CoordGrid

/**
 * Recipe for Disaster: Freeing the Lumbridge Guide, per the OSRS Wiki walkthrough: Inspect the
 * Guide, ask Wizard Traiborn, pass the egg, milk and flour quizzes (picks pinned), use an
 * ingredient on the cake tin, bake it on the range and use the Cake of Guidance on the Guide.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdLumbridgeGuidePlaythroughTest {
    @Test
    fun GameTestState.`freeing the lumbridge guide playthrough`() =
        runPlaythrough(
            playthrough(RFD_GUIDE, RfdGuide::class, RecipeForDisaster::class) {
                // Another Cook's Quest done and the council frozen (the dining room's cutscene).
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                for (quest in listOf(BIG_CHOMPY, BIOHAZARD, DEMON_SLAYER, MURDER_MYSTERY, NATURE_SPIRIT, WITCHS_HOUSE)) {
                    completeOtherQuest(quest)
                }
                setLevel("cooking", 40)

                standAt(DINING, teleport = true)
                locOp(
                    "hundred_guide_base",
                    "Inspect",
                    near = GUIDE,
                    radius = 1,
                    options = listOf("Yes, I'm sure I can make a cake."),
                    expectDialogue = true,
                )
                expectState(RfdGuide.GUIDE_INSPECTED)

                // Out of the time bubble through the hall barrier, then on foot to the Wizards' Tower.
                locOp("hundred_portal_door3", "Pass-through", near = HALL_BARRIER, radius = 0)
                expectNear(RecipeForDisaster.HALL_SIDE, radius = 3)
                talk("traiborn", at = TRAIBORN, options = listOf("Ask about helping the Lumbridge Guide."))
                expectState(RfdGuide.TOLD)

                give("egg")
                give("bucket_milk")
                give("pot_flour")
                // Each quiz rolls its question per round: 0 is Reldo, the goblins' level, the 'm' item.
                pinRandom(0, 0, 0)
                talk(
                    "traiborn",
                    at = TRAIBORN,
                    options = listOf("Ask about helping the Lumbridge Guide.", "Okay. Let's start!", "Reldo", "Reldo", "Reldo"),
                )
                expectVarbit("100guide_eggdone", 1)
                pinRandom(0, 0, 0)
                talk("traiborn", at = TRAIBORN, options = listOf("Ask about helping the Lumbridge Guide.", "Okay. I'm ready!", "2", "2", "2"))
                expectVarbit("100guide_milkdone", 1)
                pinRandom(0, 0, 0)
                talk(
                    "traiborn",
                    at = TRAIBORN,
                    options = listOf("Ask about helping the Lumbridge Guide.", "Quiz me!", "Mind Talisman", "Mind Talisman", "Mind Talisman"),
                )
                expectState(RfdGuide.ENCHANTED)
                expectCarrying("100guide_egg")
                expectCarrying("100guide_bucket_milk")
                expectCarrying("100guide_pot_flour")

                give("cake_tin")
                useOnHeld("100guide_egg", "cake_tin")
                expectCarrying("100guide_guidecake_uncooked")
                standAt(KITCHEN, teleport = true)
                useOnLoc("100guide_guidecake_uncooked", "cooksquestrange", near = RANGE, radius = 2)
                expectState(RfdGuide.BAKED)

                standAt(DINING, teleport = true)
                useOnLoc("100guide_guidecake", "hundred_guide_base", near = GUIDE, radius = 1, expectDialogue = true)
                expectComplete()
            }
        )

    private companion object {
        val GUIDE = CoordGrid(1865, 5325, 0)
        /** Where the hall doors land you. */
        val DINING = RecipeForDisaster.FROM_HALL
        val HALL_BARRIER = CoordGrid(1867, 5323, 0)
        val TRAIBORN = coords("1_48_49_40_21")
        val KITCHEN = CoordGrid(3209, 3214, 0)
        val RANGE = CoordGrid(3212, 3215, 0)
    }
}
