package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.setSkillXpOverride
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.syncQuestPoints
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI.Companion.MONKEY_MADNESS_I
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.awowogei.RfdAwowogei
import org.rsmod.content.quests.recipefordisaster.awowogei.RfdAwowogei.Companion.RFD_AWOWOGEI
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
import org.rsmod.content.quests.recipefordisaster.pirate.RfdPirate
import org.rsmod.content.quests.recipefordisaster.pirate.RfdPirate.Companion.RFD_PIRATE
import org.rsmod.game.type.stat.StatType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Recipe for Disaster: each freed council member pays exactly the OSRS Wiki's rewards, also when
 * the player closes Aris's last line, or the game is saved during it and the server then dies (the item is gone
 * and the end state saved by then, so a skipped reward could never be claimed again; a real logout closes the
 * chat before it saves). Also Pirate Pete's 31 Cooking (Wiki: boostable).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdRewardsTest {
    @Test
    fun GameTestState.`the mountain dwarf pays 1,000 Slayer and Cooking`() = free(DWARF, End.Read)

    @Test
    fun GameTestState.`the mountain dwarf pays when the last line is closed`() = free(DWARF, End.Close)

    @Test
    fun GameTestState.`the mountain dwarf has paid in a save taken during the last line`() = free(DWARF, End.Saved)

    @Test
    fun GameTestState.`the goblin generals pay 1,000 Cooking, Farming and Crafting`() = free(GOBLINS, End.Read)

    @Test
    fun GameTestState.`the goblin generals pay when the last line is closed`() = free(GOBLINS, End.Close)

    @Test
    fun GameTestState.`the goblin generals have paid in a save taken during the last line`() = free(GOBLINS, End.Saved)

    @Test
    fun GameTestState.`pirate pete pays 1,000 Cooking, Crafting, Fishing and Smithing`() = free(PIRATE, End.Read)

    @Test
    fun GameTestState.`pirate pete pays when the last line is closed`() = free(PIRATE, End.Close)

    @Test
    fun GameTestState.`pirate pete has paid in a save taken during the last line`() = free(PIRATE, End.Saved)

    @Test
    fun GameTestState.`the lumbridge guide pays 2,500 Cooking and Magic`() = free(GUIDE, End.Read)

    @Test
    fun GameTestState.`the lumbridge guide pays when the last line is closed`() = free(GUIDE, End.Close)

    @Test
    fun GameTestState.`the lumbridge guide has paid in a save taken during the last line`() = free(GUIDE, End.Saved)

    @Test
    fun GameTestState.`king awowogei pays 10,000 Cooking and Agility`() = free(AWOWOGEI, End.Read)

    @Test
    fun GameTestState.`king awowogei pays when the last line is closed`() = free(AWOWOGEI, End.Close)

    @Test
    fun GameTestState.`king awowogei has paid in a save taken during the last line`() = free(AWOWOGEI, End.Saved)

    @Test
    fun GameTestState.`sir amik pays 4,000 Cooking and Hitpoints`() = free(AMIK, End.Read)

    @Test
    fun GameTestState.`sir amik pays when the last line is closed`() = free(AMIK, End.Close)

    @Test
    fun GameTestState.`sir amik has paid in a save taken during the last line`() = free(AMIK, End.Saved)

    @Test
    fun GameTestState.`skrach pays 1,500 Woodcutting, Cooking, Crafting and Ranged`() = free(OGRE, End.Read)

    @Test
    fun GameTestState.`skrach pays when the last line is closed`() = free(OGRE, End.Close)

    @Test
    fun GameTestState.`skrach has paid in a save taken during the last line`() = free(OGRE, End.Saved)

    @Test
    fun GameTestState.`evil dave pays 7,000 Cooking`() = free(DAVE, End.Read)

    @Test
    fun GameTestState.`evil dave pays when the last line is closed`() = free(DAVE, End.Close)

    @Test
    fun GameTestState.`evil dave has paid in a save taken during the last line`() = free(DAVE, End.Saved)

    @Test
    fun GameTestState.`pirate pete needs 31 cooking and a boost counts`() =
        runPlaythrough(
            playthrough(RFD_PIRATE, RfdPirate::class, RecipeForDisaster::class) {
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                setLevel("cooking", 30)
                standAt(PIRATE.side, teleport = true)
                locOp(PIRATE.statue, "Inspect", near = PIRATE.at, radius = 1)
                expectMessage("You need level 31 Cooking to help Pirate Pete.")
                expectState(0)
                server("a +1 Cooking boost") { it.statMap.setCurrentLevel(stats.cooking, 31.toByte()) }
                locOp(PIRATE.statue, "Inspect", near = PIRATE.at, radius = 1, expectDialogue = true)
                expectState(RfdPirate.PETE_INSPECTED)
            }
        )

    private class Member(
        val quest: QuestDef,
        val script: KClass<out PluginScript>,
        val ready: Int,
        val food: String,
        val statue: String,
        val at: CoordGrid,
        val side: CoordGrid,
        val xp: Int,
        val skills: List<StatType>,
        val varbits: List<Pair<String, Int>> = emptyList(),
        val prepare: PlaythroughBuilder.() -> Unit = {},
    )

    /** How the player leaves Aris's last line. */
    private enum class End {
        Read,
        Close,
        /** Saved as it is and loaded again, the chat never closed (an autosave, then a crash). */
        Saved,
    }

    private fun GameTestState.free(member: Member, end: End) =
        runPlaythrough(
            playthrough(member.quest, member.script, RecipeForDisaster::class) {
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                forceState(member.ready)
                member.prepare(this)
                for ((varbit, value) in member.varbits) setVarbit(varbit, value)
                give(member.food)
                standAt(member.side, teleport = true)
                var pointsBefore = 0
                val xpBefore = HashMap<StatType, Int>()
                server("reward baseline at 1x") {
                    for (stat in WATCHED) {
                        it.setSkillXpOverride(stat, 1.0)
                        xpBefore[stat] = it.statMap.getFineXP(stat)
                    }
                    it.syncQuestPoints()
                    pointsBefore = it.questPoints
                }
                useOnLoc(
                    member.food,
                    member.statue,
                    near = member.at,
                    radius = 1,
                    expectDialogue = true,
                    closeAt = if (end == End.Close) CloseAt.AfterPages(0) else null,
                    relogWhen = if (end == End.Saved) ({ it.questState(member.quest) >= member.quest.complete }) else null,
                )
                expectComplete()
                expectNotCarrying(member.food)
                // Once only: a relog, another Inspect and a second helping pay nothing more.
                relog()
                for ((varbit, value) in member.varbits) setVarbit(varbit, value)
                give(member.food)
                useOnLoc(member.food, member.statue, near = member.at, radius = 1)
                expectCarrying(member.food)
                locOp(member.statue, "Inspect", near = member.at, radius = 1, expectDialogue = true)
                server("exactly the Wiki's rewards, once") {
                    assertEquals(member.quest.questPoints, it.questPoints - pointsBefore, "quest points")
                    for (stat in WATCHED) {
                        // Fine xp: tenths.
                        val expected = if (stat in member.skills) member.xp * 10 else 0
                        assertEquals(expected, it.statMap.getFineXP(stat) - xpBefore.getValue(stat), stat.internalName)
                    }
                }
            }
        )

    private companion object {
        val SPICES = listOf("red", "yellow", "brown", "orange")

        /** Every skill any of them pays, so one paying another's reward fails too. */
        val WATCHED
            get() =
                listOf(
                    stats.slayer,
                    stats.cooking,
                    stats.farming,
                    stats.crafting,
                    stats.fishing,
                    stats.smithing,
                    stats.magic,
                    stats.agility,
                    stats.hitpoints,
                    stats.woodcutting,
                    stats.ranged,
                )

        val DWARF
            get() =
                Member(
                    RFD_DWARF,
                    RfdDwarf::class,
                    RfdDwarf.CAKE_MADE,
                    "hundred_dwarf_cool_rockcake",
                    "hundred_dwarf_ambassador_base",
                    CoordGrid(1862, 5321, 0),
                    CoordGrid(1863, 5320, 0),
                    1000,
                    listOf(stats.slayer, stats.cooking),
                )

        val GOBLINS
            get() =
                Member(
                    RFD_GOBLINS,
                    RfdGoblins::class,
                    RfdGoblins.GOB_SLOP,
                    "100goblin_compromise_mush",
                    "hundred_goblin2_base",
                    CoordGrid(1862, 5327, 0),
                    CoordGrid(1863, 5326, 0),
                    1000,
                    listOf(stats.cooking, stats.farming, stats.crafting),
                )

        val PIRATE
            get() =
                Member(
                    RFD_PIRATE,
                    RfdPirate::class,
                    RfdPirate.FISHCAKE_COOKED,
                    "hundred_pirate_fishcake",
                    "hundred_pirate_base",
                    CoordGrid(1862, 5323, 0),
                    CoordGrid(1863, 5322, 0),
                    1000,
                    listOf(stats.cooking, stats.crafting, stats.fishing, stats.smithing),
                )

        val GUIDE
            get() =
                Member(
                    RFD_GUIDE,
                    RfdGuide::class,
                    RfdGuide.BAKED,
                    "100guide_guidecake",
                    "hundred_guide_base",
                    CoordGrid(1865, 5325, 0),
                    CoordGrid(1863, 5322, 0),
                    2500,
                    listOf(stats.cooking, stats.magic),
                )

        val AWOWOGEI
            get() =
                Member(
                    RFD_AWOWOGEI,
                    RfdAwowogei::class,
                    RfdAwowogei.COOKED,
                    "hundred_ilm_cooked_stuffed_snake",
                    "hundred_monkey_base",
                    CoordGrid(1865, 5319, 0),
                    CoordGrid(1863, 5320, 0),
                    10_000,
                    listOf(stats.cooking, stats.agility),
                ) {
                    completeOtherQuest(MONKEY_MADNESS_I)
                    give("mm_amulet_of_monkey_speak")
                    wear("mm_amulet_of_monkey_speak")
                }

        val AMIK
            get() =
                Member(
                    RFD_AMIK,
                    RfdAmik::class,
                    RfdAmik.COOK_TOLD,
                    "chickenquest_brulee_mixture_supreme",
                    "hundred_varze_base",
                    CoordGrid(1865, 5321, 0),
                    CoordGrid(1863, 5322, 0),
                    4000,
                    listOf(stats.cooking, stats.hitpoints),
                )

        val OGRE
            get() =
                Member(
                    RFD_OGRE,
                    RfdOgre::class,
                    RfdOgre.JUBBLY_COOKED,
                    "100_jubbly_meat_cooked",
                    "hundred_ogre_base",
                    CoordGrid(1864, 5329, 0),
                    CoordGrid(1863, 5322, 0),
                    1500,
                    listOf(stats.woodcutting, stats.cooking, stats.crafting, stats.ranged),
                )

        val DAVE
            get() =
                Member(
                    RFD_DAVE,
                    RfdDave::class,
                    RfdDave.CONFIRMED,
                    "hundred_dave_stew",
                    "hundred_dave_base",
                    CoordGrid(1865, 5323, 0),
                    CoordGrid(1863, 5322, 0),
                    7000,
                    listOf(stats.cooking),
                    varbits =
                        SPICES.flatMap { listOf("hundred_dave_$it" to 1, "hundred_dave_${it}_target" to 1) },
                )
    }
}
