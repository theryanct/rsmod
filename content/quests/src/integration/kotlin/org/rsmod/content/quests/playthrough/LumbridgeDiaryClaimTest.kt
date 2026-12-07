package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.areas.city.lumbridge.npcs.HatiusCosaintus
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.map.CoordGrid

/** Mikasi (Lumbridge & Draynor taskmaster): the Easy, then the Medium claim (Transcript:Mikasi). */
@Execution(ExecutionMode.SAME_THREAD)
class LumbridgeDiaryClaimTest {
    @Test
    fun GameTestState.`mikasi gives explorer's ring 2 after the easy claim`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class, HatiusCosaintus::class) {
                server("every Lumbridge Easy and Medium task done") { p ->
                    val diaries = AchievementDiaries()
                    DiaryTask.entries
                        .filter { it.region == DiaryRegion.Lumbridge && it.tier in setOf(DiaryTier.Easy, DiaryTier.Medium) }
                        .forEach { diaries.complete(p, it) }
                }
                talk("mikasi_lumbridge_diary", at = MIKASI)
                expectCarrying("lumbridge_ring_easy")
                talk("mikasi_lumbridge_diary", at = MIKASI)
                expectCarrying("lumbridge_ring_medium")
                expectCarrying("diary_med_lamp")
                expectVarbit("lumbridge_medium_reward", 1)
            }
        )

    private companion object {
        /** npcs.toml 0_50_50_34_14. */
        val MIKASI = CoordGrid(3234, 3214, 0)
    }
}
