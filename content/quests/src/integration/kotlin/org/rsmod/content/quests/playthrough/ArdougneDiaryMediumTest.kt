package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.ArdougneEasyScript
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.map.CoordGrid

/**
 * Ardougne Medium (world 2026-12-07): the new hooks set exactly their Quest Helper bit
 * (ArdougneMedium: bits 13-21, 23-25 of `ardounge_achievement_diary`).
 */
@Execution(ExecutionMode.SAME_THREAD)
class ArdougneDiaryMediumTest {
    private fun GameTestState.task(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT, CooksAssistant::class, ArdougneEasyScript::class, DiaryTabScript::class,
                block = block,
            )
        )

    private fun PlaythroughBuilder.expectBits(bits: Long) {
        server("Ardougne task varps") { p ->
            assertEquals(bits, AchievementDiaries().taskBits(p, DiaryRegion.Ardougne), "bits")
        }
    }

    @Test
    fun GameTestState.`21 picking up nightshade in the skavid caves`() = task {
        standAt(NIGHTSHADE.translateX(1), teleport = true)
        pickUp("nightshade", near = NIGHTSHADE, radius = 1)
        expectCarrying("nightshade")
        expectBits(1L shl 21)
        expectVarbit("ardougne_med_count", 1)
    }

    private companion object {
        val NIGHTSHADE = CoordGrid(2528, 9415, 0)
    }
}
