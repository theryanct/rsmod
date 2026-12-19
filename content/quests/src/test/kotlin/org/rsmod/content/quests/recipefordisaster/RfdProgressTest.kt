package org.rsmod.content.quests.recipefordisaster

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.opentest4j.AssertionFailedError
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.amik.RfdAmik
import org.rsmod.content.quests.recipefordisaster.awowogei.RfdAwowogei
import org.rsmod.content.quests.recipefordisaster.awowogei.SnakePit
import org.rsmod.content.quests.recipefordisaster.dave.RfdDave
import org.rsmod.content.quests.recipefordisaster.dwarf.RfdDwarf
import org.rsmod.content.quests.recipefordisaster.goblins.RfdGoblins
import org.rsmod.content.quests.recipefordisaster.guide.RfdGuide
import org.rsmod.content.quests.recipefordisaster.ogre.RfdOgre
import org.rsmod.content.quests.recipefordisaster.pirate.RfdPirate

/**
 * Every saved progress number of Recipe for Disaster's parts means what Quest Helper says it means:
 * the step the player does next at that value. No game world. The tables are Quest Helper's own
 * `steps.put(value, step)` lines (077d235), not our constants. A number that is valid but sits on
 * the wrong step fails here (Skrach's and Pirate Pete's ran behind, 2026-12-18).
 *
 * The name to pin is the step that tells the player what our code makes them do next. Where a step
 * branches on what they carry (goTalkToCook, goLearnHowToMakeFishCake, savePete), read the branch:
 * with the ground ingredients in hand, 80 and 90 send them to the Cook and 100 combines.
 *
 * Not pinned: RecipeForDisaster.FROZEN (3), which has no step (every RFD*.java's isCompleted waits
 * for 3 before its part begins); Awowogei's NAMED, EATEN and TREE_*, which are other varbits than
 * his progress; and each part's end value, which the Quest Helper check compares with the cache.
 */
class RfdProgressTest {
    @Test
    fun `the first part follows quest helper`() =
        pinned(
            START,
            RecipeForDisaster.FETCHING to "goGiveCookItems",
            RecipeForDisaster.HANDED_IN to "enterDiningRoom",
        )

    @Test
    fun `the mountain dwarf follows quest helper`() =
        pinned(
            DWARF,
            RfdDwarf.DWARF_INSPECTED to "goGiveAle",
            RfdDwarf.MET_ROHAK to "goGiveAle",
            RfdDwarf.DRUNK to "haveCakeMade",
            RfdDwarf.PAID to "haveCakeMadeP2",
            RfdDwarf.CAKE_MADE to "giveCakeToDwarf",
        )

    @Test
    fun `the goblin generals follow quest helper`() =
        pinned(
            GOBLINS,
            RfdGoblins.GOB_INSPECTED to "goTalkCook1",
            RfdGoblins.GOB_CHARCOAL to "goTalkCook2",
            RfdGoblins.GOB_EXPLODED to "goTalkCook3",
            RfdGoblins.GOB_TOLD to "goGetIngredients",
            RfdGoblins.GOB_SLOP to "goGiveSlop",
        )

    @Test
    fun `pirate pete follows quest helper`() =
        pinned(
            PIRATE,
            RfdPirate.PETE_INSPECTED to "goTalkToCook",
            RfdPirate.COOK_TOLD to "goTalkToCook",
            RfdPirate.MURPHY_TOLD to "talkToMurphyAgain",
            RfdPirate.GEARED to "goTalkToNung",
            RfdPirate.NUNG_TASK to "goGetHides",
            RfdPirate.HIDES_DONE to "goBringNungWire",
            RfdPirate.PEN_OPEN to "goLearnHowToMakeFishCake",
            RfdPirate.RECIPE_KNOWN to "savePete",
        )

    @Test
    fun `the lumbridge guide follows quest helper`() =
        pinned(
            GUIDE,
            RfdGuide.GUIDE_INSPECTED to "goTalkToTrailborn",
            RfdGuide.TOLD to "goTalkToTrailborn",
            RfdGuide.ENCHANTED to "saveGuide",
            RfdGuide.BAKED to "saveGuide",
        )

    @Test
    fun `evil dave follows quest helper`() =
        pinned(
            DAVE,
            RfdDave.DAVE_INSPECTED to "goTalkToEvilDave",
            RfdDave.TOLD_STEW to "goTalkToDoris",
            RfdDave.SPICES to "makeStew",
            RfdDave.CONFIRMED to "goGiveStewToEvilDave",
        )

    @Test
    fun `skrach uglogwee follows quest helper`() =
        pinned(
            OGRE,
            RfdOgre.SKRACH_INSPECTED to "talkToRantz",
            RfdOgre.AGREED to "talkToRantzOnCoast",
            RfdOgre.TREE_DOWN to "useAxeOnTree",
            RfdOgre.TRIMMED to "useAxeOnTreeAgain",
            RfdOgre.HOLLOWED to "talkToRantzOnCoastAgain",
            RfdOgre.ARROW_SHOT to "getChildrenToKaramja",
            RfdOgre.CHOMPY_COOKED to "talkToRantzAfterReturn",
            RfdOgre.RETURNED to "talkToRantzAfterReturn",
            RfdOgre.TOLD_JUBBLY to "getJubbly",
            RfdOgre.JUBBLY_PLUCKED to "getJubbly",
            RfdOgre.JUBBLY_COOKED to "saveSkrach",
        )

    @Test
    fun `sir amik varze follows quest helper`() =
        pinned(
            AMIK,
            RfdAmik.AMIK_INSPECTED to "goAskCook",
            RfdAmik.COOK_TOLD to "saveAmik",
        )

    @Test
    fun `king awowogei follows quest helper`() =
        pinned(
            AWOWOGEI,
            RfdAwowogei.INSPECTED to "talkToAwowogei",
            RfdAwowogei.KING_ASKED to "talkToWiseMonkeys",
            SnakePit.DISH_KNOWN to "prepareMeal",
            RfdAwowogei.STUFFED to "prepareMeal",
            RfdAwowogei.COOKING_TOLD to "prepareMeal",
            RfdAwowogei.COOKED to "prepareMeal",
        )

    @Test
    fun `skrach's old numbers are caught`() {
        val old =
            listOf(
                20 to "talkToRantzOnCoast",
                30 to "useAxeOnTree",
                50 to "useAxeOnTreeAgain",
                60 to "talkToRantzOnCoastAgain",
                70 to "getChildrenToKaramja",
                80 to "talkToRantzAfterReturn",
                100 to "getJubbly",
            )
        for (number in old) {
            assertThrows(AssertionFailedError::class.java, { pinned(OGRE, number) }, "$number")
        }
    }

    @Test
    fun `pirate pete's old numbers are caught`() {
        val old =
            listOf(
                5 to "goTalkToCook",
                20 to "talkToMurphyAgain",
                30 to "goTalkToNung",
                60 to "goBringNungWire",
                90 to "savePete",
            )
        for (number in old) {
            assertThrows(AssertionFailedError::class.java, { pinned(PIRATE, number) }, "$number")
        }
    }

    private fun pinned(steps: Map<Int, String>, vararg ours: Pair<Int, String>) {
        for ((value, step) in ours) {
            assertEquals(step, steps[value], "Quest Helper's step at $value")
        }
        val values = ours.map { it.first }
        assertTrue(values.zipWithNext().all { (a, b) -> a < b }, "progress only goes up: $values")
    }

    private companion object {
        /** RFDStart.java */
        val START =
            mapOf(
                0 to "talkToCook",
                1 to "goGiveCookItems",
                2 to "enterDiningRoom",
            )

        /** RFDDwarf.java */
        val DWARF =
            mapOf(
                0 to "goInspectDwarf",
                10 to "goGiveAle",
                20 to "goGiveAle",
                30 to "haveCakeMade",
                40 to "haveCakeMadeP2",
                50 to "giveCakeToDwarf",
            )

        /** RFDGoblins.java */
        val GOBLINS =
            mapOf(
                0 to "goInspectGoblin",
                5 to "goTalkCook1",
                10 to "goTalkCook2",
                15 to "goTalkCook3",
                30 to "goGetIngredients",
                35 to "goGiveSlop",
            )

        /** RFDPiratePete.java */
        val PIRATE =
            mapOf(
                0 to "goInspectPete",
                10 to "goTalkToCook",
                20 to "goTalkToCook",
                30 to "talkToMurphyAgain",
                40 to "goTalkToNung",
                50 to "goGetHides",
                60 to "goTalkToNungAgain",
                70 to "goBringNungWire",
                80 to "goLearnHowToMakeFishCake",
                90 to "goLearnHowToMakeFishCake",
                100 to "savePete",
            )

        /** RFDLumbridgeGuide.java */
        val GUIDE =
            mapOf(
                0 to "goInspectGuide",
                1 to "goTalkToTrailborn",
                2 to "goTalkToTrailborn",
                3 to "saveGuide",
                4 to "saveGuide",
            )

        /** RFDEvilDave.java */
        val DAVE =
            mapOf(
                0 to "goInspectEvilDave",
                1 to "goTalkToEvilDave",
                2 to "goTalkToDoris",
                3 to "makeStew",
                4 to "goGiveStewToEvilDave",
            )

        /** RFDSkrachUglogwee.java */
        val OGRE =
            mapOf(
                0 to "goInspectSkrach",
                10 to "talkToRantz",
                20 to "talkToRantz",
                30 to "talkToRantzOnCoast",
                40 to "talkToRantzOnCoast",
                50 to "useAxeOnTree",
                60 to "useAxeOnTreeAgain",
                70 to "talkToRantzOnCoastAgain",
                80 to "getChildrenToKaramja",
                90 to "talkToRantzAfterReturn",
                100 to "talkToRantzAfterReturn",
                110 to "getJubbly",
                120 to "getJubbly",
                130 to "getJubbly",
                140 to "getJubbly",
                150 to "getJubbly",
                160 to "saveSkrach",
            )

        /** RFDSirAmikVarze.java */
        val AMIK =
            mapOf(
                0 to "goInspectPete",
                5 to "goAskCook",
                10 to "saveAmik",
            )

        /** RFDAwowogei.java */
        val AWOWOGEI =
            mapOf(
                0 to "goInspectSkrach",
                5 to "talkToAwowogei",
                10 to "talkToWiseMonkeys",
                15 to "prepareMeal",
                20 to "prepareMeal",
                30 to "prepareMeal",
                40 to "prepareMeal",
            )
    }
}
