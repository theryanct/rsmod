package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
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
import org.rsmod.content.other.diaries.MorytaniaEasyScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/** Live Medium tiers whose taskmaster only paid out Easy: Jarr (Desert) and Le-sabrè (Morytania). */
@Execution(ExecutionMode.SAME_THREAD)
class DiaryMediumClaimTest {
    private fun GameTestState.claim(
        script: KClass<out PluginScript>,
        region: DiaryRegion,
        npc: String,
        at: CoordGrid,
        easy: String,
        medium: String,
        rewardVarbit: String,
    ) =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class, script) {
                server("every $region Easy and Medium task done") { p ->
                    val diaries = AchievementDiaries()
                    DiaryTask.entries
                        .filter { it.region == region && it.tier in setOf(DiaryTier.Easy, DiaryTier.Medium) }
                        .forEach { diaries.complete(p, it) }
                }
                talk(npc, at = at, options = listOf("Bye!"))
                expectCarrying(easy)
                talk(npc, at = at, options = listOf("Bye!"))
                expectCarrying(medium)
                expectCarrying("diary_med_lamp")
                expectVarbit(rewardVarbit, 1)
            }
        )

    @Test
    fun GameTestState.`jarr gives desert amulet 2 after the easy claim`() =
        claim(DesertEasyScript::class, DiaryRegion.Desert, "jarr_desert_diary", JARR, "desert_amulet_easy", "desert_amulet_medium", "desert_medium_reward")

    @Test
    fun GameTestState.`le-sabre gives morytania legs 2 after the easy claim`() =
        claim(MorytaniaEasyScript::class, DiaryRegion.Morytania, "lesabre_mort_diary", LE_SABRE, "morytania_legs_easy", "morytania_legs_medium", "morytania_medium_reward")

    private companion object {
        val JARR = CoordGrid(3302, 3122, 0)
        val LE_SABRE = CoordGrid(3465, 3478, 0)
    }
}
