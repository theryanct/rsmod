package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.playthrough.RfdPrerequisites.rfdPrerequisites
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster.Companion.RFD_INTRO
import org.rsmod.content.quests.recipefordisaster.amik.RfdAmik
import org.rsmod.content.quests.recipefordisaster.amik.RfdAmik.Companion.RFD_AMIK
import org.rsmod.content.quests.recipefordisaster.dave.RfdDave
import org.rsmod.content.quests.recipefordisaster.dave.RfdDave.Companion.RFD_DAVE
import org.rsmod.content.quests.recipefordisaster.dwarf.RfdDwarf
import org.rsmod.content.quests.recipefordisaster.dwarf.RfdDwarf.Companion.RFD_DWARF
import org.rsmod.content.quests.recipefordisaster.goblins.RfdGoblins
import org.rsmod.content.quests.recipefordisaster.goblins.RfdGoblins.Companion.RFD_GOBLINS
import org.rsmod.content.quests.recipefordisaster.guide.RfdGuide
import org.rsmod.content.quests.recipefordisaster.guide.RfdGuide.Companion.RFD_GUIDE
import org.rsmod.content.quests.recipefordisaster.ogre.RfdOgre
import org.rsmod.content.quests.recipefordisaster.ogre.RfdOgre.Companion.RFD_OGRE
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Parts of Recipe for Disaster refuse to start with any one of their Wiki requirements missing and
 * everything else done ([RfdPrerequisites]). Pirate Pete's refusal is in [RfdRewardsTest], Sir Amik's
 * quest points in [RfdSirAmikPlaythroughTest] and King Awowogei's in [RfdAwowogeiTest].
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdRefusalsTest {
    @Test
    fun GameTestState.`the cook wants 10 cooking before the first part`() =
        runPlaythrough(
            playthrough(RFD_INTRO, RecipeForDisaster::class, CooksAssistant::class) {
                rfdPrerequisites()
                setLevel("cooking", 9)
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
                expectMessage("You need level 10 Cooking to start Recipe for Disaster.")
                expectState(0)
            }
        )

    @Test
    fun GameTestState.`the mountain dwarf wants fishing contest`() =
        refuses(
            RFD_DWARF,
            RfdDwarf::class,
            "hundred_dwarf_ambassador_base",
            at = CoordGrid(1862, 5321, 0),
            from = CoordGrid(1863, 5320, 0),
            message = "You need to have completed Fishing Contest to help the dwarf.",
            quests = listOf("Fishing Contest"),
        )

    @Test
    fun GameTestState.`the goblin generals want goblin diplomacy`() =
        refuses(
            RFD_GOBLINS,
            RfdGoblins::class,
            "hundred_goblin1_base",
            at = CoordGrid(1862, 5325, 0),
            from = CoordGrid(1863, 5326, 0),
            message = "You need to have completed Goblin Diplomacy to help the generals.",
            quests = listOf("Goblin Diplomacy"),
        )

    @Test
    fun GameTestState.`evil dave wants each of his quests`() =
        refuses(
            RFD_DAVE,
            RfdDave::class,
            "hundred_dave_base",
            at = CoordGrid(1865, 5323, 0),
            from = CoordGrid(1863, 5322, 0),
            message = "You don't have the requirements to help Evil Dave.",
            quests = listOf("Gertrude's Cat", "Shadow of the Storm"),
        )

    @Test
    fun GameTestState.`the lumbridge guide wants each of his quests and 40 cooking`() =
        refuses(
            RFD_GUIDE,
            RfdGuide::class,
            "hundred_guide_base",
            at = CoordGrid(1865, 5325, 0),
            from = CoordGrid(1863, 5322, 0),
            message = "You don't have the requirements to help the Lumbridge Guide.",
            quests =
                listOf("Big Chompy Bird Hunting", "Biohazard", "Demon Slayer", "Murder Mystery", "Nature Spirit", "Witch's House"),
            cooking = 40,
        )

    @Test
    fun GameTestState.`skrach uglogwee wants big chompy bird hunting`() =
        refuses(
            RFD_OGRE,
            RfdOgre::class,
            "hundred_ogre_base",
            at = CoordGrid(1864, 5329, 0),
            from = CoordGrid(1863, 5327, 0),
            message = "You need to have completed Big Chompy Bird Hunting to help Skrach Uglogwee.",
            quests = listOf("Big Chompy Bird Hunting"),
        )

    @Test
    fun GameTestState.`sir amik varze wants each of his quests`() =
        refuses(
            RFD_AMIK,
            RfdAmik::class,
            "hundred_varze_base",
            at = CoordGrid(1865, 5321, 0),
            from = CoordGrid(1863, 5322, 0),
            message = "You don't have the requirements to help Sir Amik Varze.",
            quests = listOf("Family Crest", "Heroes' Quest", "Shilo Village", "Underground Pass", "Waterfall Quest"),
            started = listOf("Legends' Quest"),
        )

    /** Inspects [statue] with each of [quests] one step short, each of [started] not begun, then one [cooking] level short. */
    private fun GameTestState.refuses(
        part: QuestDef,
        script: KClass<out PluginScript>,
        statue: String,
        at: CoordGrid,
        from: CoordGrid,
        message: String,
        quests: List<String>,
        started: List<String> = emptyList(),
        cooking: Int? = null,
    ) =
        runPlaythrough(
            playthrough(part, script, RecipeForDisaster::class) {
                rfdPrerequisites()
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                standAt(from, teleport = true)
                for (name in quests) {
                    val quest = BuiltQuests.all.first { it.name == name }
                    setOtherQuestState(quest, quest.complete - 1)
                    locOp(statue, "Inspect", near = at, radius = 1)
                    expectMessage(message)
                    expectState(0)
                    completeOtherQuest(quest)
                }
                for (name in started) {
                    val quest = BuiltQuests.all.first { it.name == name }
                    setOtherQuestState(quest, 0)
                    locOp(statue, "Inspect", near = at, radius = 1)
                    expectMessage(message)
                    expectState(0)
                    setOtherQuestState(quest, 1)
                }
                if (cooking != null) {
                    setLevel("cooking", cooking - 1)
                    locOp(statue, "Inspect", near = at, radius = 1)
                    expectMessage(message)
                    expectState(0)
                }
            }
        )

    private companion object {
        val COOK = coords("0_50_50_8_15")
    }
}
