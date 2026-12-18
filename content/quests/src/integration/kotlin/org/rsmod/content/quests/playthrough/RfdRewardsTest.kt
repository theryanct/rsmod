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
import org.rsmod.content.quests.framework.syncQuestPoints
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.dwarf.RfdDwarf
import org.rsmod.content.quests.recipefordisaster.dwarf.RfdDwarf.Companion.RFD_DWARF
import org.rsmod.content.quests.recipefordisaster.goblins.RfdGoblins
import org.rsmod.content.quests.recipefordisaster.goblins.RfdGoblins.Companion.RFD_GOBLINS
import org.rsmod.content.quests.recipefordisaster.guide.RfdGuide
import org.rsmod.content.quests.recipefordisaster.guide.RfdGuide.Companion.RFD_GUIDE
import org.rsmod.content.quests.recipefordisaster.pirate.RfdPirate
import org.rsmod.content.quests.recipefordisaster.pirate.RfdPirate.Companion.RFD_PIRATE
import org.rsmod.game.type.stat.StatType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Recipe for Disaster: each freed council member pays exactly the OSRS Wiki's rewards, also when
 * the player closes Aris's last line (the item is gone and the end state saved by then, so a
 * skipped reward could never be claimed again). Also Pirate Pete's 31 Cooking (Wiki: boostable).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdRewardsTest {
    @Test
    fun GameTestState.`the mountain dwarf pays 1,000 Slayer and Cooking`() = free(DWARF, close = false)

    @Test
    fun GameTestState.`the mountain dwarf pays when the last line is closed`() = free(DWARF, close = true)

    @Test
    fun GameTestState.`the goblin generals pay 1,000 Cooking, Farming and Crafting`() = free(GOBLINS, close = false)

    @Test
    fun GameTestState.`the goblin generals pay when the last line is closed`() = free(GOBLINS, close = true)

    @Test
    fun GameTestState.`pirate pete pays 1,000 Cooking, Crafting, Fishing and Smithing`() = free(PIRATE, close = false)

    @Test
    fun GameTestState.`pirate pete pays when the last line is closed`() = free(PIRATE, close = true)

    @Test
    fun GameTestState.`the lumbridge guide pays 2,500 Cooking and Magic`() = free(GUIDE, close = false)

    @Test
    fun GameTestState.`the lumbridge guide pays when the last line is closed`() = free(GUIDE, close = true)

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
    )

    private fun GameTestState.free(member: Member, close: Boolean) =
        runPlaythrough(
            playthrough(member.quest, member.script, RecipeForDisaster::class) {
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                forceState(member.ready)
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
                    closeAt = if (close) CloseAt.AfterPages(0) else null,
                )
                expectComplete()
                expectNotCarrying(member.food)
                server("exactly the Wiki's rewards") {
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
        /** Every skill any of the four pays, so one paying another's reward fails too. */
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
                    RfdPirate.COOKED,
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
    }
}
