package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.FremennikEliteScript
import org.rsmod.content.other.diaries.FremennikHardScript
import org.rsmod.content.other.diaries.FremennikMediumScript
import org.rsmod.content.other.diaries.NorthWestEasyScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.lunardiplomacy.LunarDiplomacy.Companion.LUNAR_DIPLOMACY
import org.rsmod.content.skills.runecraft.Runecraft
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Fremennik Elite (skilling 2026-12-08): Quest Helper FremennikElite's bits (31, then
 * fremennik_achievement_diary2 0-4). 56 astral runes in one craft and Thorodin's elite claim. The
 * God Wars tasks (35, 36) are blocked until GWD is built (BACKLOG).
 */
@Execution(ExecutionMode.SAME_THREAD)
class FremennikDiaryEliteTest {
    private fun PlaythroughBuilder.expectDiary2(value: Int) {
        server("fremennik_achievement_diary2 == $value") { p ->
            val varp =
                PlaythroughTypes.varps[PlaythroughNames.varp("fremennik_achievement_diary2")]!!
            assertEquals(value, p.vars[varp], "fremennik_achievement_diary2")
        }
    }

    private fun GameTestState.task(
        vararg scripts: KClass<out PluginScript>,
        block: PlaythroughBuilder.() -> Unit,
    ) =
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT,
                CooksAssistant::class,
                DiaryTabScript::class,
                *scripts,
                block = block,
            )
        )

    @Test
    fun GameTestState.`32 fifty-six astral runes in one craft`() =
        task(Runecraft::class) {
            // 82 Runecraft: two astral runes per essence (RunecraftData multipleEvery 82), 28 ->
            // 56.
            setLevel("runecrafting", 82)
            completeOtherQuest(LUNAR_DIPLOMACY) // the astral altar needs it (Ryan 12-08)
            give("blankrune_high", 28)
            standAt(ASTRAL_ALTAR, teleport = true)
            locOp("astral_altar", "Craft-rune", near = ASTRAL_ALTAR, radius = 12)
            expectCarrying("astralrune", 56)
            expectDiary2(1 shl 0)
            expectVarbit("fremennik_elite_count", 1)
        }

    @Test
    fun GameTestState.`fewer than 56 astral runes is not the elite task`() =
        task(Runecraft::class) {
            setLevel("runecrafting", 82)
            completeOtherQuest(LUNAR_DIPLOMACY) // the astral altar needs it (Ryan 12-08)
            give("blankrune_high", 27)
            standAt(ASTRAL_ALTAR, teleport = true)
            locOp("astral_altar", "Craft-rune", near = ASTRAL_ALTAR, radius = 12)
            expectCarrying("astralrune", 54)
            expectDiary2(0)
        }

    @Test
    fun GameTestState.`thorodin gives sea boots 4 after the hard claim`() =
        task(
            NorthWestEasyScript::class,
            FremennikMediumScript::class,
            FremennikHardScript::class,
            FremennikEliteScript::class,
        ) {
            setVarp("fremennik_achievement_diary", ALL_EASY_MEDIUM_HARD or (1 shl 31))
            setVarp("fremennik_achievement_diary2", ALL_ELITE2)
            setVarbit("fremennik_easy_reward", 1)
            setVarbit("fremennik_medium_reward", 1)
            setVarbit("fremennik_hard_reward", 1)
            relogHere()
            talk("viking_frem_diary", at = THORODIN, options = listOf("Bye!"))
            expectCarrying("fremennik_boots_elite")
            expectCarrying("diary_elite_lamp")
            expectVarbit("fremennik_elite_reward", 1)
            relog()
            expectVarbit("fremennik_elite_count", 6)
            expectVarbit("fremennik_diary_elite_complete", 1)
        }

    @Test
    fun GameTestState.`thorodin refuses the elite claim before the hard one`() =
        task(
            NorthWestEasyScript::class,
            FremennikMediumScript::class,
            FremennikHardScript::class,
            FremennikEliteScript::class,
        ) {
            setVarp("fremennik_achievement_diary", 1 shl 31)
            setVarp("fremennik_achievement_diary2", ALL_ELITE2)
            relogHere()
            talk("viking_frem_diary", at = THORODIN, options = listOf("Bye!"))
            expectNotCarrying("fremennik_boots_elite")
            expectVarbit("fremennik_elite_reward", 0)
        }

    private companion object {
        /** RunecraftData: the astral altar on Lunar Isle. */
        val ASTRAL_ALTAR = CoordGrid(2157, 3863, 0)
        val THORODIN = CoordGrid(2659, 3627, 0)
        /** QH FremennikEasy bits 1-10, Medium 11-20 (16 unused), Hard 21 + 23-30 (22 unused). */
        const val ALL_EASY_MEDIUM_HARD =
            (0x1FFFFE and (1 shl 16).inv()) or (1 shl 21) or (0xFF shl 23)
        /** QH FremennikElite: fremennik_achievement_diary2 bits 0-4. */
        const val ALL_ELITE2 = 0x1F
    }
}
