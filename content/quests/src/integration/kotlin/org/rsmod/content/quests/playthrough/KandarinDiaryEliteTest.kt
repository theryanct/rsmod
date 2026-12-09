package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.minigames.teamrewards.BaRoleLevels
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.KandarinEliteScript
import org.rsmod.content.other.diaries.KandarinHardScript
import org.rsmod.content.other.diaries.KandarinMediumScript
import org.rsmod.content.other.diaries.NorthWestEasyScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Kandarin Elite (skilling 2026-12-08): Quest Helper KandarinElite's `kandarin_achievement_diary2`
 * bits 5-11 (= 37-43). The blackboard after Connad's free role levels (Ryan 12-08),
 * the five-shark progress (caught then cooked; another task in between resets it, Wiki) and the
 * 'Wedge''s elite claim. The skill hooks (dwarf weed, stamina mix, rune hasta, pyre ship,
 * Catherby Teleport) sit beside the Medium/Hard ones in their skills.
 */
@Execution(ExecutionMode.SAME_THREAD)
class KandarinDiaryEliteTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Kandarin task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Kandarin), "bits")
        }
        expectVarbit("kandarin_elite_count", 1)
    }

    private fun GameTestState.task(vararg scripts: KClass<out PluginScript>, block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class, *scripts, block = block)
        )

    @Test
    fun GameTestState.`37 every role to level 5 from connad, then the blackboard`() =
        task(KandarinEliteScript::class, BaRoleLevels::class) {
            standAt(CONNAD.translate(1, 0), teleport = true)
            talk("barbassault_barbarian_commander", at = CONNAD, options = listOf("Every role to level 5."))
            expectVarbit("barbassult_rolelevel_heal", 5)
            locOp("barbassault_blackboard", "Read", near = BLACKBOARD, radius = 3)
            idle(1)
            expectOnlyBit(37)
        }

    @Test
    fun GameTestState.`the blackboard below level 5 in a role is not the task`() =
        task(KandarinEliteScript::class) {
            setVarbit("barbassult_rolelevel_att", 5)
            setVarbit("barbassult_rolelevel_def", 5)
            setVarbit("barbassult_rolelevel_col", 5)
            setVarbit("barbassult_rolelevel_heal", 4)
            locOp("barbassault_blackboard", "Read", near = BLACKBOARD, radius = 3)
            idle(1)
            server("no Kandarin bits") { p ->
                assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Kandarin), "bits")
            }
        }

    @Test
    fun GameTestState.`39 five sharks caught then five cooked`() = task {
        server("five caught, five cooked") { p ->
            val diaries = AchievementDiaries()
            // Cooking before five are caught counts nothing.
            diaries.kandarinSharkCooked(p)
            repeat(5) { diaries.kandarinSharkCaught(p) }
            repeat(4) { diaries.kandarinSharkCooked(p) }
            assertFalse(diaries.isDone(p, DiaryTask.KandarinFiveSharks), "done after four cooked")
            diaries.kandarinSharkCooked(p)
            assertTrue(diaries.isDone(p, DiaryTask.KandarinFiveSharks), "not done after five cooked")
        }
        expectOnlyBit(39)
    }

    @Test
    fun GameTestState.`another task in between resets the shark progress`() = task {
        server("caught, other task, cooked") { p ->
            val diaries = AchievementDiaries()
            repeat(5) { diaries.kandarinSharkCaught(p) }
            diaries.complete(p, DiaryTask.KandarinBlackboard)
            repeat(5) { diaries.kandarinSharkCooked(p) }
            assertFalse(diaries.isDone(p, DiaryTask.KandarinFiveSharks), "progress survived another task")
        }
    }

    @Test
    fun GameTestState.`the wedge gives kandarin headgear 4 after the hard claim`() =
        task(NorthWestEasyScript::class, KandarinMediumScript::class, KandarinHardScript::class, KandarinEliteScript::class) {
            setVarp("kandarin_achievement_diary", ALL_EASY_MEDIUM_HARD1)
            setVarp("kandarin_achievement_diary2", ALL_HARD2 or ALL_ELITE2)
            setVarbit("kandarin_easy_reward", 1)
            setVarbit("kandarin_medium_reward", 1)
            setVarbit("kandarin_hard_reward", 1)
            relogHere()
            talk("seers_diary_wedge", at = WEDGE, options = listOf("Bye!"))
            expectCarrying("seers_headband_elite")
            expectCarrying("diary_elite_lamp")
            expectVarbit("kandarin_elite_reward", 1)
            relog()
            expectVarbit("kandarin_elite_count", 7)
            expectVarbit("kandarin_diary_elite_complete", 1)
        }

    @Test
    fun GameTestState.`the wedge refuses the elite claim before the hard one`() =
        task(NorthWestEasyScript::class, KandarinMediumScript::class, KandarinHardScript::class, KandarinEliteScript::class) {
            setVarp("kandarin_achievement_diary2", ALL_ELITE2)
            relogHere()
            talk("seers_diary_wedge", at = WEDGE, options = listOf("Bye!"))
            expectNotCarrying("seers_headband_elite")
            expectVarbit("kandarin_elite_reward", 0)
        }

    private companion object {
        /** Quest Helper KandarinElite: the barbassault_blackboard at 2535,3569. */
        val BLACKBOARD = CoordGrid(2535, 3569, 0)
        /** Commander Connad (world spawn 0_39_55_38_54). */
        val CONNAD = CoordGrid(2534, 3574, 0)
        val WEDGE = CoordGrid(2759, 3476, 0)
        /** QH KandarinEasy bits 1-11, Medium 12-25, Hard 26-31 (varp 1) and 0-4 (varp 2), Elite 5-11 (varp 2). */
        const val ALL_EASY_MEDIUM_HARD1 = 0xFFE or 0x3FFF000 or (0x3F shl 26)
        const val ALL_HARD2 = 0x1F
        const val ALL_ELITE2 = 0x7F shl 5
    }
}
