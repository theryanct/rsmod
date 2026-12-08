package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.MorytaniaEasyScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.ghostsahoy.GhostsAhoyRobes
import org.rsmod.map.CoordGrid

/**
 * Morytania Medium (world 2026-12-07): the new hooks set exactly their Quest Helper bit
 * (MorytaniaMedium: bits 12-22 of `morytania_achievement_diary`).
 */
@Execution(ExecutionMode.SAME_THREAD)
class MorytaniaDiaryMediumTest {
    private fun GameTestState.task(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT, CooksAssistant::class, MorytaniaEasyScript::class, GhostsAhoyRobes::class,
                DiaryTabScript::class,
                block = block,
            )
        )

    private fun PlaythroughBuilder.expectBits(bits: Long) {
        server("Morytania task varps") { p ->
            assertEquals(bits, AchievementDiaries().taskBits(p, DiaryRegion.Morytania), "bits")
        }
    }

    @Test
    fun GameTestState.`21 emptying an ectophial returns to port phasmatys`() = task {
        give("ectophial")
        standAt(LUMBRIDGE, teleport = true)
        heldOp("ectophial", "Empty")
        idle(6)
        server("at the Ectofuntus") { p -> check(p.coords.x in 3640..3680 && p.coords.z in 3500..3540) { "at ${p.coords}" } }
        expectBits(1L shl 21)
        expectVarbit("morytania_med_count", 1)
    }

    private companion object {
        val LUMBRIDGE = CoordGrid(3222, 3218, 0)
    }
}
