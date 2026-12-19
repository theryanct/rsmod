package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster.Companion.RFD_INTRO
import org.rsmod.content.quests.recipefordisaster.amik.RfdAmik
import org.rsmod.content.quests.recipefordisaster.amik.RfdAmik.Companion.RFD_AMIK
import org.rsmod.content.quests.recipefordisaster.pirate.RfdPirate
import org.rsmod.content.quests.recipefordisaster.pirate.RfdPirate.Companion.RFD_PIRATE
import org.rsmod.map.CoordGrid

/**
 * The Lumbridge Cook with several parts of Recipe for Disaster on the go: his "Speak about ..." menu
 * lists every part that needs him, each entry reaches its own part, and a part leaves the menu once he
 * has nothing more to say about it.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdCookMenuTest {
    @Test
    fun GameTestState.`the cook lists every part that needs him and each entry reaches its part`() =
        runPlaythrough(
            playthrough(RFD_AMIK, RfdAmik::class, RfdPirate::class, RecipeForDisaster::class) {
                completeOtherQuest(COOKS_ASSISTANT)
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                setOtherQuestState(RFD_PIRATE, RfdPirate.PETE_INSPECTED)
                forceState(RfdAmik.AMIK_INSPECTED)
                standAt(KITCHEN, teleport = true)

                talk(
                    "cook",
                    at = COOK,
                    options =
                        listOf(
                            "Speak about Freeing Sir Amik Varze",
                            "More...",
                            "More...",
                            "Protecting Sir Amik Varze",
                            "Protecting the Dwarf",
                        ),
                )
                server("every part offered") { assertOffered(RFD_INTRO.name, RFD_PIRATE.name, RFD_AMIK.name) }
                expectState(RfdAmik.COOK_TOLD)
                expectVarbit("100_pirate_quest_var", RfdPirate.PETE_INSPECTED)

                // Sir Amik needs nothing more from him; Pirate Pete still does.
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
                            "More...",
                            "Thanks!",
                        ),
                )
                server("sir amik gone from the menu") { assertOffered(RFD_INTRO.name, RFD_PIRATE.name) }
                expectVarbit("100_pirate_quest_var", RfdPirate.COOK_TOLD)
                expectState(RfdAmik.COOK_TOLD)
            }
        )

    private fun assertOffered(vararg quests: String) {
        assertEquals(quests.toList(), QuestTalk.lastDispatch?.offered, "the Cook's \"Speak about ...\" entries")
    }

    private companion object {
        val KITCHEN = CoordGrid(3209, 3214, 0)
        val COOK = coords("0_50_50_8_15")
    }
}
