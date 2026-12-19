package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.playthrough.RfdPrerequisites.rfdPrerequisites
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.amik.RfdAmik.Companion.RFD_AMIK
import org.rsmod.content.quests.recipefordisaster.awowogei.RfdAwowogei.Companion.RFD_AWOWOGEI
import org.rsmod.content.quests.recipefordisaster.dave.RfdDave.Companion.RFD_DAVE
import org.rsmod.content.quests.recipefordisaster.dwarf.RfdDwarf.Companion.RFD_DWARF
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale
import org.rsmod.content.quests.recipefordisaster.goblins.RfdGoblins.Companion.RFD_GOBLINS
import org.rsmod.content.quests.recipefordisaster.guide.RfdGuide
import org.rsmod.content.quests.recipefordisaster.guide.RfdGuide.Companion.RFD_GUIDE
import org.rsmod.content.quests.recipefordisaster.ogre.RfdOgre.Companion.RFD_OGRE
import org.rsmod.content.quests.recipefordisaster.pirate.RfdPirate.Companion.RFD_PIRATE
import org.rsmod.map.CoordGrid

/**
 * From the last council member freed to the open portal. The other seven are set as freed at the start
 * of every test here, and the Lumbridge Guide is one cake away.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdFinaleStoryTest {
    @Test
    fun GameTestState.`freeing the last member restarts time and opens the portal`() =
        story {
            lastMember()
            useOnLoc("100guide_guidecake", "hundred_guide_base", near = GUIDE, radius = 1, expectDialogue = true)
            expectHeard("TEMPUS PROCEDIT!")
            expectComplete()
            expectVarbit("hundred_main_quest_var", RfdFinale.PORTAL_OPEN)
            expectNear(RfdFinale.CASTLE_SIDE, radius = 2)

            // Time runs again: the doors lead out of and into the castle's own room.
            locOp("hundred_lumbridge_door", "Open", near = KITCHEN_DOOR, radius = 2, from = RecipeForDisaster.INSIDE_KITCHEN_DOOR)
            expectNear(RecipeForDisaster.KITCHEN_SIDE, radius = 1)
            talk("cook", at = COOK)
            expectHeard("You jumped in right behind him and fought him to the death!")
            locOp("hundred_lumbridge_door", "Open", near = KITCHEN_DOOR, radius = 2, from = KITCHEN_DOOR)
            expectNear(RecipeForDisaster.INSIDE_KITCHEN_DOOR, radius = 1)
            talk("hundred_aris2")
            expectHeard("Follow him into the portal and make sure he never leaves again!")
        }

    @Test
    fun GameTestState.`closing the last member's chat still opens the portal`() =
        story {
            lastMember()
            useOnLoc("100guide_guidecake", "hundred_guide_base", near = GUIDE, radius = 1, expectDialogue = true, closeAt = CloseAt.AfterPages(1))
            idle(3)
            expectComplete()
            expectVarbit("hundred_main_quest_var", RfdFinale.PORTAL_OPEN)
            expectNear(RfdFinale.CASTLE_SIDE, radius = 2)
        }

    @Test
    fun GameTestState.`the dining room's culinaromancer shows while the council is frozen and is gone after`() =
        runBasicGameTest {
            val base = cacheTypes.npcs.values.first { it.internalName == "hundred_culinaromancer" }
            assertEquals("hundred_culinaromancer_base", cacheTypes.npcs[base.multiNpc[RecipeForDisaster.FROZEN].toInt()]?.internalName)
            for (stage in listOf(RfdFinale.PORTAL_OPEN, RfdFinale.COMPLETE)) {
                assertEquals(-1, base.multiNpc[stage].toInt(), "his form at stage $stage")
            }
        }

    private fun GameTestState.story(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(playthrough(RFD_GUIDE, RfdGuide::class, RecipeForDisaster::class, RfdFinale::class, block = block))

    private fun PlaythroughBuilder.lastMember() {
        rfdPrerequisites()
        setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
        for (member in OTHERS) completeOtherQuest(member)
        forceState(RfdGuide.BAKED)
        give("100guide_guidecake")
        standAt(DINING, teleport = true)
    }

    private companion object {
        val OTHERS: List<QuestDef> = listOf(RFD_DWARF, RFD_GOBLINS, RFD_PIRATE, RFD_DAVE, RFD_OGRE, RFD_AMIK, RFD_AWOWOGEI)
        val GUIDE = CoordGrid(1865, 5325, 0)
        val DINING = CoordGrid(1863, 5322, 0)
        val KITCHEN_DOOR = CoordGrid(3207, 3217, 0)
        val COOK = coords("0_50_50_8_15")
    }
}
