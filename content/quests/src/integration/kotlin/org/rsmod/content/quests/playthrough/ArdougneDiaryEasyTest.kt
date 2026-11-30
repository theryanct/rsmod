package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.ArdougneCloakScript
import org.rsmod.content.other.diaries.ArdougneEasyScript
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.xplamps.XpLampScript
import org.rsmod.content.quests.biohazard.Biohazard
import org.rsmod.content.quests.biohazard.Biohazard.Companion.BIOHAZARD
import org.rsmod.content.quests.magearena.WildernessAccess
import org.rsmod.map.CoordGrid

/** P2b Achievement Diaries: Ardougne Easy (Ryan 2026-11-29). */
@Execution(ExecutionMode.SAME_THREAD)
class ArdougneDiaryEasyTest {
    class Deps @Inject constructor(val diaries: AchievementDiaries)

    @Test
    fun GameTestState.`a task completes once and the tier completes after all ten`() {
        resetQuestTalk()
        runInjectedGameTest(Deps::class, null) { deps ->
            val d = deps.diaries
            d.complete(player, DiaryTask.ArdyLever)
            d.complete(player, DiaryTask.ArdyLever)
            assertEquals(1, d.doneCount(player, DiaryRegion.Ardougne, DiaryTier.Easy), "idempotent")
            for (task in DiaryTask.of(DiaryRegion.Ardougne, DiaryTier.Easy)) d.complete(player, task)
            assertEquals(10, d.doneCount(player, DiaryRegion.Ardougne, DiaryTier.Easy))
            assertTrue(d.tierComplete(player, DiaryRegion.Ardougne, DiaryTier.Easy))
            // Medium has no tasks yet: never complete (the Thieving boost stays dormant).
            assertTrue(!d.tierComplete(player, DiaryRegion.Ardougne, DiaryTier.Medium))
            // world review: a hook re-completing a done task (two hooks in one tick) sends no
            // second "Well done" / "Congratulations".
            client.clearOutgoing()
            d.complete(player, DiaryTask.ArdyProbita)
            d.complete(player, DiaryTask.ArdyLever)
            assertNoMessageSent()
        }
    }

    @Test
    fun GameTestState.`haggling silk to 60 coins each completes the task`() =
        runPlaythrough(
            playthrough(BIOHAZARD, Biohazard::class, ArdougneEasyScript::class) {
                give("silk", 2)
                talk("silk_merchant", options = listOf("120 coins.", "I'll give it to you for 60."))
                expectNotCarrying("silk")
                expectCarrying("coins")
                expectVarbit("ardougne_easy_count", 1)
            }
        )

    @Test
    fun GameTestState.`the ardougne lever completes the task`() =
        runPlaythrough(
            playthrough(BIOHAZARD, WildernessAccess::class, ArdougneEasyScript::class) {
                locOp("wildinlever", "Pull", near = LEVER)
                expectVarbit("ardougne_easy_count", 1)
            }
        )

    @Test
    fun GameTestState.`two-pints gives the easy rewards once all tasks are done`() =
        runPlaythrough(
            playthrough(BIOHAZARD, Biohazard::class, ArdougneEasyScript::class, DiaryTabScript::class) {
                // All ten Easy task bits (real OSRS bits 0,1,2,4,5,6,7,9,11,12).
                setVarp("ardounge_achievement_diary", 0x1AF7)
                talk("ardy_twopints_diary")
                expectCarrying("ardy_cape_easy")
                expectCarrying("diary_easy_lamp")
                expectVarbit("ardougne_easy_reward", 1)
                // A relog: the task varp is saved and the login recount rebuilds the tab's count.
                relog()
                expectVarbit("ardougne_easy_count", 10)
                expectVarbit("ardougne_diary_easy_complete", 1)
            }
        )

    @Test
    fun GameTestState.`ardougne cloak 1 teleports to the monastery, unlimited`() =
        runPlaythrough(
            playthrough(BIOHAZARD, Biohazard::class, ArdougneCloakScript::class) {
                give("ardy_cape_easy")
                repeat(2) {
                    standAt(LEVER, teleport = true)
                    heldOp("ardy_cape_easy", "Monastery Teleport")
                    idle(6)
                    expectNear(MONASTERY, radius = 3)
                }
                expectCarrying("ardy_cape_easy")
            }
        )

    @Test
    fun GameTestState.`the diary easy lamp needs a skill of 30`() =
        runPlaythrough(
            playthrough(BIOHAZARD, Biohazard::class, XpLampScript::class) {
                setLevel("fishing", 29)
                give("diary_easy_lamp")
                heldOp("diary_easy_lamp", "Rub", settle = false)
                pauseButton("xpreward:universe", 14)
                expectCarrying("diary_easy_lamp")
            }
        )

    private companion object {
        val MONASTERY = CoordGrid(2606, 3221, 0)
        val LEVER = CoordGrid(2561, 3311, 0)
    }
}
