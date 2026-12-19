package org.rsmod.content.quests.recipefordisaster

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.opentest4j.AssertionFailedError
import org.rsmod.content.quests.recipefordisaster.amik.RfdAmik
import org.rsmod.content.quests.recipefordisaster.awowogei.RfdAwowogei
import org.rsmod.content.quests.recipefordisaster.awowogei.SnakePit
import org.rsmod.content.quests.recipefordisaster.dave.RfdDave
import org.rsmod.content.quests.recipefordisaster.dwarf.RfdDwarf
import org.rsmod.content.quests.recipefordisaster.finale.FinaleBosses
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale
import org.rsmod.content.quests.recipefordisaster.goblins.RfdGoblins
import org.rsmod.content.quests.recipefordisaster.guide.RfdGuide
import org.rsmod.content.quests.recipefordisaster.ogre.RfdOgre
import org.rsmod.content.quests.recipefordisaster.pirate.RfdPirate

/**
 * Every saved progress number of Recipe for Disaster's parts means what Quest Helper says it means:
 * the step the player does next at that value. No game world.
 *
 * Which steps Quest Helper has at a value is read from tools/quest-check/qh_steps.tsv (generated
 * from its source, one `recipefordisaster@<varbit>` group per part). Typed here: the one step that
 * our code makes the player do next. A valid number on the wrong step fails (Skrach's and Pirate
 * Pete's ran behind, 2026-12-18).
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
            RecipeForDisaster.FETCHING to "talkToCookAgain",
            RecipeForDisaster.HANDED_IN to "enterDiningRoom",
        )

    @Test
    fun `the mountain dwarf follows quest helper`() =
        pinned(
            DWARF,
            RfdDwarf.DWARF_INSPECTED to "talkToKaylee",
            RfdDwarf.MET_ROHAK to "talkToOldDwarf",
            RfdDwarf.DRUNK to "talkToOldDwarfMore",
            RfdDwarf.PAID to "talkToOldDwarfWithIngredients",
            RfdDwarf.CAKE_MADE to "useRockCakeOnDwarf",
        )

    @Test
    fun `the goblin generals follow quest helper`() =
        pinned(
            GOBLINS,
            RfdGoblins.GOB_INSPECTED to "talkToCook",
            RfdGoblins.GOB_CHARCOAL to "talkToCook",
            RfdGoblins.GOB_EXPLODED to "talkToCookAfterChar",
            RfdGoblins.GOB_TOLD to "dyeOrange",
            RfdGoblins.GOB_SLOP to "useSlopOnGoblin",
        )

    @Test
    fun `pirate pete follows quest helper`() =
        pinned(
            PIRATE,
            RfdPirate.PETE_INSPECTED to "talkToCook",
            RfdPirate.COOK_TOLD to "talkToMurphy",
            RfdPirate.MURPHY_TOLD to "talkToMurphyAgain",
            RfdPirate.GEARED to "talkToNung",
            RfdPirate.NUNG_TASK to "returnToNung",
            RfdPirate.HIDES_DONE to "giveNungWire",
            RfdPirate.PEN_OPEN to "killCrab",
            RfdPirate.RECIPE_KNOWN to "useCrabOnKelp",
        )

    @Test
    fun `the lumbridge guide follows quest helper`() =
        pinned(
            GUIDE,
            RfdGuide.GUIDE_INSPECTED to "talkToTraiborn",
            RfdGuide.TOLD to "talkToTraiborn",
            RfdGuide.ENCHANTED to "mixIngredients",
            RfdGuide.BAKED to "useCakeOnLumbridgeGuide",
        )

    @Test
    fun `evil dave follows quest helper`() =
        pinned(
            DAVE,
            RfdDave.DAVE_INSPECTED to "talkToEvilDave",
            RfdDave.TOLD_STEW to "talkToDoris",
            RfdDave.SPICES to "makeStew",
            RfdDave.CONFIRMED to "useStewOnEvilDave",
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
            RfdOgre.ARROW_SHOT to "cookChompy",
            RfdOgre.CHOMPY_COOKED to "talkToRantzAfterReturn",
            RfdOgre.RETURNED to "talkToRantzAfterReturn",
            RfdOgre.TOLD_JUBBLY to "killJubbly",
            RfdOgre.JUBBLY_PLUCKED to "cookJubbly",
            RfdOgre.JUBBLY_COOKED to "useJubblyOnSkrach",
        )

    @Test
    fun `sir amik varze follows quest helper`() =
        pinned(
            AMIK,
            RfdAmik.AMIK_INSPECTED to "talkToCook",
            RfdAmik.COOK_TOLD to "useBruleeOnVarze",
        )

    @Test
    fun `king awowogei follows quest helper`() =
        pinned(
            AWOWOGEI,
            RfdAwowogei.INSPECTED to "talkToAwowogei",
            RfdAwowogei.KING_ASKED to "talkToWiseMonkeys",
            SnakePit.DISH_KNOWN to "stuffSnake",
            RfdAwowogei.STUFFED to "enterCookingHole",
            RfdAwowogei.COOKING_TOLD to "cookSnake",
            RfdAwowogei.COOKED to "useSnakeOnAwowogei",
        )

    @Test
    fun `the finale follows quest helper`() = pinned(START, RfdFinale.PORTAL_OPEN to "enterPortal")

    /**
     * RFDFinal.java, hundred_minionskilled_tally: 1 is killedAgrith, 2 killedFlambeed, .. 5 killedMother (one
     * of her six forms; she starts white, the air one).
     */
    @Test
    fun `the finale's bosses come in quest helper's order`() {
        val order =
            listOf(
                "hundred_minion1",
                "hundred_minion2",
                "hundred_minion3",
                "hundred_minion4",
                "hundred_minion5_air",
                "hundred_culinaromancer_final",
            )
        assertEquals(order, FinaleBosses.ALL.map { it.npc().internalName }, "the next boss, by number beaten")
    }

    @Test
    fun `skrach's old numbers are caught`() =
        caught(
            OGRE,
            20 to "talkToRantzOnCoast",
            30 to "useAxeOnTree",
            50 to "useAxeOnTreeAgain",
            60 to "talkToRantzOnCoastAgain",
            70 to "cookChompy",
            80 to "talkToRantzAfterReturn",
            100 to "killJubbly",
        )

    @Test
    fun `pirate pete's old numbers are caught`() =
        caught(
            PIRATE,
            5 to "talkToCook",
            20 to "talkToMurphyAgain",
            30 to "talkToNung",
            60 to "giveNungWire",
            90 to "useCrabOnKelp",
        )

    private fun caught(part: String, vararg old: Pair<Int, String>) {
        for (number in old) {
            assertThrows(AssertionFailedError::class.java, { pinned(part, number) }, "$part $number")
        }
    }

    private fun pinned(part: String, vararg ours: Pair<Int, String>) {
        val steps = checkNotNull(QUEST_HELPER[part]) { "no Quest Helper steps for $part" }
        for ((value, step) in ours) {
            val there = steps[value].orEmpty()
            assertTrue(step in there, "$part at $value: we send the player to $step, Quest Helper to $there")
        }
        val values = ours.map { it.first }
        assertEquals(values.distinct().sorted(), values, "$part only goes up")
    }

    private companion object {
        const val START = "hundred_main_quest_var"
        const val DWARF = "hundred_dwarf_quest"
        const val GOBLINS = "100goblin"
        const val PIRATE = "100_pirate_quest_var"
        const val GUIDE = "100guide_prog"
        const val DAVE = "hundred_dave_main"
        const val OGRE = "100_ogre_prog"
        const val AMIK = "chickenquest"
        const val AWOWOGEI = "hundred_ilm_quest"

        const val TABLE = "tools/quest-check/qh_steps.tsv"
        const val GROUP = "recipefordisaster@"

        /** Progress varbit -> value -> the names of Quest Helper's steps at that value. */
        val QUEST_HELPER: Map<String, Map<Int, Set<String>>> by lazy {
            val start = File(System.getProperty("user.dir")).absoluteFile
            val table =
                generateSequence(start) { it.parentFile }.map { File(it, TABLE) }.firstOrNull { it.isFile }
                    ?: error("no $TABLE above $start")
            table
                .readLines()
                .filter { it.startsWith(GROUP) }
                .map { it.split('\t') }
                .groupBy { it[0].removePrefix(GROUP) }
                .mapValues { (_, rows) ->
                    rows.groupBy({ it[1].toInt() }, { it[2] }).mapValues { it.value.toSet() }
                }
        }
    }
}
