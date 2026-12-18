package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.FremennikMediumScript
import org.rsmod.content.other.diaries.NorthWestEasyScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.eaglespeak.EaglesPeak
import org.rsmod.content.quests.eaglespeak.EaglesPeak.Companion.EAGLES_PEAK
import org.rsmod.content.quests.horrorfromthedeep.HorrorFromTheDeep
import org.rsmod.content.quests.horrorfromthedeep.HorrorFromTheDeep.Companion.HORROR_FROM_THE_DEEP
import org.rsmod.content.skills.mining.scripts.Mining
import org.rsmod.content.skills.thieving.Thieving
import org.rsmod.content.travel.fairyrings.FairyRingScript
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Fremennik Medium (skilling 2026-12-06). Each task runs through its REAL hook; the region's task
 * varps (`fremennik_achievement_diary`, Quest Helper FremennikMedium bits 11-20, no 16) must then
 * hold exactly that task's bit. The snowy knight is tested in the hunter module (HunterDiaryTest)
 * and the pet rock in the house (PohSuperiorGardenTest's house driver).
 */
@Execution(ExecutionMode.SAME_THREAD)
class FremennikDiaryMediumTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Fremennik task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Fremennik), "bits")
        }
        expectVarbit("fremennik_med_count", 1)
    }

    private fun PlaythroughBuilder.expectNoBits() {
        server("no Fremennik task bits") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Fremennik), "bits")
        }
    }

    private fun GameTestState.task(
        vararg scripts: KClass<out PluginScript>,
        block: PlaythroughBuilder.() -> Unit,
    ) =
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class,
                *scripts, block = block,
            )
        )

    @Test
    fun GameTestState.`11 slaying a brine rat`() = task(FremennikMediumScript::class) {
        npcKilled("olaf2_brine_rats", at = BRINE_RAT)
        expectOnlyBit(11)
    }

    @Test
    fun GameTestState.`12 the eagle from eagles' peak to the polar eyrie`() =
        task(EaglesPeak::class, FremennikMediumScript::class) {
            setOtherQuestState(EAGLES_PEAK, EaglesPeak.COMPLETE)
            give("rope")
            npcOp("eaglepeak_eagle_polar", "Quick-travel", at = PEAK_POLAR_EAGLE, expectDialogue = false)
            idle(4)
            expectNear(POLAR_EYRIE_LANDING, radius = 3)
            expectOnlyBit(12)
        }

    @Test
    fun GameTestState.`13 coal in the rellekka mine`() = task(Mining::class) {
        setLevel("mining", 99)
        give("bronze_pickaxe")
        give("bronze_bar", 26) // A full pack but one slot: the gathering stops after one.
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        standAt(RELLEKKA_COAL.translate(-1, 0), teleport = true)
        locOp("coalrock1", "Mine", near = RELLEKKA_COAL, radius = 1)
        idle(60)
        expectCarrying("coal")
        expectOnlyBit(13)
    }

    @Test
    fun GameTestState.`14 stealing from a rellekka fish stall`() = task(Thieving::class) {
        setLevel("thieving", 42)
        locOp("viking_fish_market", "Steal-from", near = RELLEKKA_FISH_STALL, radius = 1)
        idle(4)
        expectOnlyBit(14)
    }

    @Test
    fun GameTestState.`15 the fairy ring to miscellania`() = task(FairyRingScript::class) {
        setVarbit("fairyring_permission", 1)
        setVarbit("fairyring_use", 1)
        give("dramen_staff")
        wear("dramen_staff")
        standAt(ZANARIS_RING, teleport = true)
        locOp("fairyring_homehub", "Configure", near = ZANARIS_RING)
        setVarbit("fairyring_1", 0)
        setVarbit("fairyring_2", 0)
        setVarbit("fairyring_3", 0)
        // CIP: C (dial 1 twice: A, D, C), I (dial 2 as is), P (dial 3 as is).
        ifButton("fairyrings:1_clockwise")
        ifButton("fairyrings:1_clockwise")
        ifButton("fairyrings:confirm")
        idle(8)
        expectNear(MISCELLANIA_RING, radius = 3)
        expectOnlyBit(15)
    }

    @Test
    fun GameTestState.`19 the waterbirth exit ladder to the lighthouse`() =
        task(HorrorFromTheDeep::class, FremennikMediumScript::class) {
            setOtherQuestState(HORROR_FROM_THE_DEEP, HorrorFromTheDeep.COMPLETE)
            standAt(EXIT_LADDER.translate(0, -1), teleport = true)
            locOp("dagexp_exit_ladder", "Climb-up", near = EXIT_LADDER, radius = 1)
            idle(4)
            expectNear(FremennikMediumScript.LIGHTHOUSE_CAVE, radius = 2)
            expectOnlyBit(19)
        }

    @Test
    fun GameTestState.`the waterbirth exit ladder needs horror from the deep`() = task(FremennikMediumScript::class) {
        standAt(EXIT_LADDER.translate(0, -1), teleport = true)
        locOp("dagexp_exit_ladder", "Climb-up", near = EXIT_LADDER, radius = 1)
        idle(4)
        expectMessage("You need to complete Horror from the Deep to use this ladder.")
        expectNear(EXIT_LADDER, radius = 2)
        expectNoBits()
    }

    @Test
    fun GameTestState.`20 gold in the arzinian mine`() = task(Mining::class) {
        setLevel("mining", 99)
        give("bronze_pickaxe")
        give("bronze_bar", 26) // A full pack but one slot: the gathering stops after one.
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        standAt(ARZINIAN_GOLD.translate(-1, 0), teleport = true)
        locOp("goldrock1", "Mine", near = ARZINIAN_GOLD, radius = 1)
        idle(60)
        expectCarrying("gold_ore")
        expectOnlyBit(20)
    }

    @Test
    fun GameTestState.`thorodin gives fremennik sea boots 2 after the easy claim`() =
        task(NorthWestEasyScript::class, FremennikMediumScript::class) {
            setVarp("fremennik_achievement_diary", ALL_EASY_AND_MEDIUM)
            relogHere()
            talk("viking_frem_diary", at = THORODIN, options = listOf("Bye!"))
            expectCarrying("fremennik_boots_easy")
            talk("viking_frem_diary", at = THORODIN, options = listOf("Bye!"))
            expectCarrying("fremennik_boots_medium")
            expectCarrying("diary_med_lamp")
            expectVarbit("fremennik_medium_reward", 1)
            relog()
            expectVarbit("fremennik_med_count", 9)
            expectVarbit("fremennik_diary_medium_complete", 1)
        }

    @Test
    fun GameTestState.`sea boots 2 teleport to rellekka three times a day`() = task(FremennikMediumScript::class) {
        give("fremennik_boots_medium")
        repeat(3) {
            standAt(LUMBRIDGE, teleport = true)
            heldOp("fremennik_boots_medium", "Teleport")
            idle(5)
            expectNear(FremennikMediumScript.RELLEKKA_MARKET, radius = 3)
        }
        standAt(LUMBRIDGE, teleport = true)
        heldOp("fremennik_boots_medium", "Teleport")
        idle(5)
        expectNear(LUMBRIDGE, radius = 1)
    }

    @Test
    fun GameTestState.`sea boots 1 teleport once a day`() = task(FremennikMediumScript::class) {
        give("fremennik_boots_easy")
        heldOp("fremennik_boots_easy", "Teleport")
        idle(5)
        expectNear(FremennikMediumScript.RELLEKKA_MARKET, radius = 3)
        standAt(LUMBRIDGE, teleport = true)
        heldOp("fremennik_boots_easy", "Teleport")
        idle(5)
        expectNear(LUMBRIDGE, radius = 1)
    }

    private companion object {
        /** Easy bits 1-10 and Medium bits 11-15, 17-20 (Quest Helper FremennikEasy / FremennikMedium). */
        const val ALL_EASY_AND_MEDIUM = 0x1FFFFE and (1 shl 16).inv()

        /** quests npcs.toml olaf2_brine_rats (Brine Rat Cavern). */
        val BRINE_RAT = coords("0_42_158_14_23")
        /** quests npcs.toml eaglepeak_eagle_polar on the peak (3_31_77_42_35). */
        val PEAK_POLAR_EAGLE = coords("3_31_77_42_35")
        /** EaglesPeak's Eyrie.Polar landing. */
        val POLAR_EYRIE_LANDING = CoordGrid(2726, 10215, 0)
        /** Cache map: coalrock1 in the Rellekka mine. */
        val RELLEKKA_COAL = CoordGrid(2680, 3706, 0)
        /** Cache map: viking_fish_market in Rellekka's market. */
        val RELLEKKA_FISH_STALL = CoordGrid(2647, 3676, 0)
        val ZANARIS_RING = CoordGrid(2412, 4434, 0)
        /** Wiki "Fairy ring" CIP: Miscellania. */
        val MISCELLANIA_RING = CoordGrid(2513, 3884, 0)
        /** Cache map: dagexp_exit_ladder (1975,4408, plane 3). */
        val EXIT_LADDER = CoordGrid(1975, 4408, 3)
        /** Cache map: goldrock1 inside Dondakan's rock. */
        val ARZINIAN_GOLD = CoordGrid(2310, 4957, 0)
        val THORODIN = CoordGrid(2659, 3627, 0)
        val LUMBRIDGE = CoordGrid(3222, 3218, 0)

        fun coords(packed: String): CoordGrid {
            val (level, mx, mz, lx, lz) = packed.split('_').map(String::toInt)
            return CoordGrid(mx * 64 + lx, mz * 64 + lz, level)
        }
    }
}
