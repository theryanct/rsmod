package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.DesertEasyScript
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.map.CoordGrid

/**
 * Desert Hard (skilling 2026-12-07): Jarr's Hard claim and the kill hooks in [DesertEasyScript]
 * (Quest Helper DesertHard: bits 24-31 of `desert_achievement_diary`, then 0-1 of the second varp).
 */
@Execution(ExecutionMode.SAME_THREAD)
class DesertDiaryHardTest {
    private fun GameTestState.task(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT,
                CooksAssistant::class,
                DesertEasyScript::class,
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
    fun GameTestState.`27 killing the kalphite queen's airborne form`() = task {
        npcKilled("kalphite_flyingqueen", at = KQ_LAIR)
        expectBits(1L shl 27)
        expectVarbit("desert_hard_count", 1)
    }

    @Test
    fun GameTestState.`29 a dust devil in the smoke dungeon needs a slayer helmet`() = task {
        npcKilled("slayer_dustdevil", at = SMOKE_DUNGEON)
        expectBits(0L)
        setLevel("defence", 99)
        give("slayer_helm_i")
        wear("slayer_helm_i")
        npcKilled("slayer_dustdevil", at = SMOKE_DUNGEON)
        expectBits(1L shl 29)
    }

    @Test
    fun GameTestState.`31 a locust rider killed while wielding a keris`() = task {
        npcKilled("contact_locust_lance", at = SMOKE_DUNGEON)
        expectBits(0L)
        setLevel("attack", 50)
        give("contact_keris")
        wear("contact_keris")
        npcKilled("contact_locust_lance", at = SMOKE_DUNGEON)
        expectBits(1L shl 31)
    }

    @Test
    fun GameTestState.`jarr gives desert amulet 3 once every hard task is done`() = task {
        server("every Desert Easy, Medium and Hard task done") { p ->
            val diaries = AchievementDiaries()
            DiaryTask.entries
                .filter { it.region == DiaryRegion.Desert && it.tier != DiaryTier.Elite }
                .forEach { diaries.complete(p, it) }
            check(
                DiaryTask.entries.any {
                    it.region == DiaryRegion.Desert && it.tier == DiaryTier.Hard
                }
            )
        }
        talk("jarr_desert_diary", at = JARR, options = listOf("Bye!"))
        expectCarrying("desert_amulet_easy")
        talk("jarr_desert_diary", at = JARR, options = listOf("Bye!"))
        expectCarrying("desert_amulet_medium")
        talk("jarr_desert_diary", at = JARR, options = listOf("Bye!"))
        expectCarrying("desert_amulet_hard")
        expectCarrying("diary_hard_lamp")
        expectVarbit("desert_hard_reward", 1)
        expectVarbit("desert_hard_count", 10)
    }

    private companion object {
        val JARR = CoordGrid(3302, 3122, 0)
        /** Quest Helper's kalph zone (level 0 lair). */
        val KQ_LAIR = CoordGrid(3480, 9495, 0)
        /** Quest Helper's smoke zone. */
        val SMOKE_DUNGEON = CoordGrid(3260, 9380, 0)
    }
}
