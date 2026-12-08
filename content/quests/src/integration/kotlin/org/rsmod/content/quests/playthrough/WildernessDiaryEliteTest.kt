package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.WildernessEasyScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.map.CoordGrid

/**
 * Wilderness Elite 35, "Kill Callisto, Venenatis & Vet'ion." (world 2026-12-08): one part per boss;
 * the Quest Helper bit (35 of `wilderness_achievement_diary`) only once all three are dead. Vet'ion
 * counts on his real death, the enraged vetion_2 form.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WildernessDiaryEliteTest {
    private fun PlaythroughBuilder.expectBits(bits: Long) {
        server("Wilderness task varps == $bits") { p ->
            assertEquals(bits, AchievementDiaries().taskBits(p, DiaryRegion.Wilderness), "bits")
        }
    }

    private fun GameTestState.task(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT, CooksAssistant::class, WildernessEasyScript::class, DiaryTabScript::class,
                block = block,
            )
        )

    @Test
    fun GameTestState.`35 killing callisto, venenatis and vet'ion`() = task {
        npcKilled("callisto", at = BOSS_SPOT, scripted = true)
        expectBits(0L)
        npcKilled("venenatis", at = BOSS_SPOT, scripted = true)
        expectBits(0L)
        npcKilled("vetion_2", at = BOSS_SPOT, scripted = true)
        expectBits(1L shl 35)
        expectVarbit("wilderness_elite_count", 1)
    }

    @Test
    fun GameTestState.`the singles-plus bosses do not count`() = task {
        npcKilled("callisto_singles", at = BOSS_SPOT, scripted = true)
        npcKilled("venenatis_singles", at = BOSS_SPOT, scripted = true)
        npcKilled("vetion_2_single", at = BOSS_SPOT, scripted = true)
        npcKilled("callisto", at = BOSS_SPOT, scripted = true)
        npcKilled("venenatis", at = BOSS_SPOT, scripted = true)
        expectBits(0L)
    }

    private companion object {
        /** An open Wilderness tile (the green dragons' plateau, as the Medium test). */
        val BOSS_SPOT = CoordGrid(3092, 3810, 0)
    }
}
