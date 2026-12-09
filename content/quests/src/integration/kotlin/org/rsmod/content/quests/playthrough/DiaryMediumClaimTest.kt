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
import org.rsmod.content.other.diaries.ArdougneEasyScript
import org.rsmod.content.other.diaries.DesertEasyScript
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.FaladorEasyScript
import org.rsmod.content.other.diaries.MorytaniaEasyScript
import org.rsmod.content.other.diaries.VarrockEasyScript
import org.rsmod.content.other.diaries.WildernessEasyScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Every live Medium claim at its taskmaster: Jarr (Desert) and Le-sabrè (Morytania) only paid out
 * Easy before; Sir Rebral, Toby, the Lesser Fanatic and Two-pints had untested Medium claims.
 * (Karamja's gloves are claimed in the Brimhaven arena: its own tests.)
 */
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
        options: List<String> = listOf("Bye!"),
    ) =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class, script) {
                server("every $region Easy and Medium task done") { p ->
                    val diaries = AchievementDiaries()
                    DiaryTask.entries
                        .filter { it.region == region && it.tier in setOf(DiaryTier.Easy, DiaryTier.Medium) }
                        .forEach { diaries.complete(p, it) }
                }
                talk(npc, at = at, options = options)
                expectCarrying(easy)
                talk(npc, at = at, options = options)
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

    @Test
    fun GameTestState.`sir rebral gives falador shield 2 after the easy claim`() =
        claim(FaladorEasyScript::class, DiaryRegion.Falador, "white_knight_diary", SIR_REBRAL, "falador_shield_easy", "falador_shield_medium", "falador_medium_reward")

    @Test
    fun GameTestState.`toby gives varrock armour 2 after the easy claim`() =
        claim(VarrockEasyScript::class, DiaryRegion.Varrock, "toby_varrock_diary", TOBY, "varrock_armour_easy", "varrock_armour_medium", "varrock_medium_reward")

    @Test
    fun GameTestState.`the lesser fanatic gives wilderness sword 2 after the easy claim`() =
        claim(WildernessEasyScript::class, DiaryRegion.Wilderness, "lesser_fanatic_diary", FANATIC, "wilderness_sword_easy", "wilderness_sword_medium", "wilderness_medium_reward")

    @Test
    fun GameTestState.`two-pints gives ardougne cloak 2 after the easy claim`() =
        claim(ArdougneEasyScript::class, DiaryRegion.Ardougne, "ardy_twopints_diary", TWO_PINTS, "ardy_cape_easy", "ardy_cape_medium", "ardougne_medium_reward", options = emptyList())

    private companion object {
        val SIR_REBRAL = CoordGrid(2978, 3347, 0)
        val TOBY = CoordGrid(3225, 3415, 0)
        val FANATIC = CoordGrid(3121, 3516, 0)
        /** world spawn 0_40_51_14_59. */
        val TWO_PINTS = CoordGrid(2574, 3323, 0)
        val JARR = CoordGrid(3302, 3122, 0)
        val LE_SABRE = CoordGrid(3465, 3478, 0)
    }
}
