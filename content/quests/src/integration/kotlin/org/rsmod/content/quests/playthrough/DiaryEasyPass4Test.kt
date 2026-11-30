package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.bigchompy.BigChompy
import org.rsmod.content.quests.bigchompy.BigChompy.Companion.BIG_CHOMPY
import org.rsmod.content.quests.bigchompy.ChompyHats
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT

/**
 * Pass 4 of the Easy diaries (skilling 2026-11-30): the small parked content, each through its real
 * hook (Rantz's chompy hats, ...).
 */
@Execution(ExecutionMode.SAME_THREAD)
class DiaryEasyPass4Test {
    private fun PlaythroughBuilder.expectOnlyBit(region: DiaryRegion, bit: Int) {
        server("$region task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, region), "bits")
        }
    }

    @Test
    fun GameTestState.`rantz gives the ogre bowman hat at 30 chompy kills`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, BigChompy::class, ChompyHats::class) {
                completeOtherQuest(BIG_CHOMPY)
                setVarp("chompy_kills", 28)
                npcKilled("chompybird", at = RANTZ)
                give("ogre_bow")
                talk("rantz", at = RANTZ, options = listOf("Can I have a hat please?"))
                expectNotCarrying("cbhat1")
                npcKilled("chompybird", at = RANTZ)
                talk("rantz", at = RANTZ, options = listOf("Can I have a hat please?"))
                expectCarrying("cbhat1")
                expectNotCarrying("cbhat2")
                expectOnlyBit(DiaryRegion.Western, 6)
                // Claimed once: asking again gives nothing new.
                talk("rantz", at = RANTZ, options = listOf("Can I have a hat please?"))
                expectCarrying("cbhat1", 1)
            }
        )

    private companion object {
        val RANTZ = coords("0_41_46_6_37")
    }
}
