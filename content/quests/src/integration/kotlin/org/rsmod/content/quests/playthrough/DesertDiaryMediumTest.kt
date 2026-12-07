package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.DesertEasyScript
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.enakhraslament.ElTemple
import org.rsmod.map.CoordGrid

/**
 * Desert Medium (world 2026-12-07): the new hooks set exactly their Quest Helper bit
 * (DesertMedium: bits 12-23 of `desert_achievement_diary`).
 */
@Execution(ExecutionMode.SAME_THREAD)
class DesertDiaryMediumTest {
    private fun GameTestState.task(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT, CooksAssistant::class, DesertEasyScript::class, ElTemple::class,
                DiaryTabScript::class,
                block = block,
            )
        )

    private fun PlaythroughBuilder.expectBits(bits: Long) {
        server("Desert task varps") { p ->
            assertEquals(bits, AchievementDiaries().taskBits(p, DiaryRegion.Desert), "bits")
        }
    }

    @Test
    fun GameTestState.`20 rubbing the camulet teleports to enakhra's temple`() = task {
        give("camulet")
        standAt(LUMBRIDGE, teleport = true)
        heldOp("camulet", "Rub")
        idle(5)
        expectNear(CAMULET_DEST, 2)
        expectBits(1L shl 20)
        expectVarbit("desert_med_count", 1)
    }

    private companion object {
        val LUMBRIDGE = CoordGrid(3222, 3218, 0)
        val CAMULET_DEST = CoordGrid(3105, 9315, 1)
    }
}
