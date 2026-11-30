package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier

/**
 * Task <-> real OSRS varp bit, pinned per task by Quest Helper's requirement name (its
 * achievementdiaries helpers) and a keyword of the Wiki task line. Checks meaning, not just the
 * bit set (Biohazard lesson, 2026-11-29: values matched QH's list but meant different steps).
 */
class DiaryTaskBitsTest {
    private data class Row(val task: DiaryTask, val qhName: String, val bit: Int, val keyword: String)

    private val rows =
        listOf(
            // QH ArdougneEasy (ARDOUNGE_ACHIEVEMENT_DIARY).
            Row(DiaryTask.ArdyCromperty, "notEssMine", 0, "Cromperty"),
            Row(DiaryTask.ArdyCake, "notStealCake", 1, "cake"),
            Row(DiaryTask.ArdySilk, "notSellSilk", 2, "silk"),
            Row(DiaryTask.ArdyAltar, "notEastArdyAltar", 4, "altar"),
            Row(DiaryTask.ArdyTrawler, "notFishingTrawler", 5, "Trawler"),
            Row(DiaryTask.ArdyTrainingCamp, "notEnterCombatCamp", 6, "Combat Training Camp"),
            Row(DiaryTask.ArdyTindel, "notIdentifySword", 7, "rusted sword"),
            Row(DiaryTask.ArdyLever, "notWildyLever", 9, "lever"),
            Row(DiaryTask.ArdyAleck, "notAlecksEmporium", 11, "Aleck"),
            Row(DiaryTask.ArdyProbita, "notProbitaPet", 12, "Probita"),
            // QH LumbridgeEasy (LUMB_DRAY_ACHIEVEMENT_DIARY).
            Row(DiaryTask.LumbDraynorAgility, "notDrayAgi", 1, "Draynor Village agility"),
            Row(DiaryTask.LumbCaveBug, "notKillCaveBug", 2, "Cave bug"),
            Row(DiaryTask.LumbSedridor, "notSedridor", 3, "Sedridor"),
            Row(DiaryTask.LumbWaterRunes, "notWaterRune", 4, "water runes"),
            Row(DiaryTask.LumbHans, "notHans", 5, "Hans"),
            Row(DiaryTask.LumbPickpocket, "notPickpocket", 6, "Pickpocket"),
            Row(DiaryTask.LumbOak, "notOak", 7, "oak logs"),
            Row(DiaryTask.LumbZombie, "notKillZombie", 8, "Zombie"),
            Row(DiaryTask.LumbAnchovies, "notFishAnchovies", 9, "Anchovies"),
            Row(DiaryTask.LumbBread, "notBread", 10, "Bread"),
            Row(DiaryTask.LumbIron, "notIron", 11, "Iron ore"),
            Row(DiaryTask.LumbHam, "notEnterHAM", 12, "H.A.M."),
            // QH VarrockEasy (VARROCK_ACHIEVEMENT_DIARY).
            Row(DiaryTask.VarrockThessalia, "notThessalia", 1, "Thessalia"),
            Row(DiaryTask.VarrockAubury, "notAubury", 2, "Aubury"),
            Row(DiaryTask.VarrockIron, "notIron", 3, "Iron"),
            Row(DiaryTask.VarrockPlank, "notPlank", 4, "plank"),
            Row(DiaryTask.VarrockStronghold, "notStrongholdSecond", 5, "Stronghold"),
            Row(DiaryTask.VarrockFence, "notFence", 6, "fence"),
            Row(DiaryTask.VarrockDyingTree, "notDyingTree", 7, "dying tree"),
            Row(DiaryTask.VarrockNewspaper, "notNews", 8, "newspaper"),
            Row(DiaryTask.VarrockDogBone, "notDogBone", 9, "bone"),
            Row(DiaryTask.VarrockBowl, "notBowl", 10, "bowl"),
            Row(DiaryTask.VarrockKudos, "notKudos", 11, "Kudos"),
            Row(DiaryTask.VarrockEarthRunes, "notEarthRune", 12, "Earth runes"),
            Row(DiaryTask.VarrockTrout, "notTrout", 13, "trout"),
            Row(DiaryTask.VarrockTeaStall, "notTeaStall", 14, "Tea stall"),
            // QH FaladorEasy (FALADOR_ACHIEVEMENT_DIARY).
            Row(DiaryTask.FaladorCrest, "notFamilyCrest", 0, "family crest"),
            Row(DiaryTask.FaladorWall, "notClimbedWall", 1, "wall"),
            Row(DiaryTask.FaladorSarah, "notSarahFarmingShop", 2, "Sarah"),
            Row(DiaryTask.FaladorHaircut, "notGotHaircut", 3, "Hairdresser"),
            Row(DiaryTask.FaladorPump, "notFilledWater", 4, "pump"),
            Row(DiaryTask.FaladorDuck, "notKilledDuck", 5, "duck"),
            Row(DiaryTask.FaladorMindTiara, "notMindTiara", 6, "mind tiara"),
            Row(DiaryTask.FaladorEntrana, "notEntrana", 7, "Entrana"),
            Row(DiaryTask.FaladorStrut, "notMotherloadMine", 8, "strut"),
            Row(DiaryTask.FaladorSecurityBook, "notGotSecurityBook", 9, "security book"),
            Row(DiaryTask.FaladorBluriteLimbs, "notBluriteLimbs", 10, "Blurite Limbs"),
        )

    @Test
    fun `every task sits on its real Quest Helper bit`() {
        for (r in rows) {
            assertEquals(r.bit, r.task.bit, "${r.task} (QH ${r.qhName})")
            assertTrue(r.keyword in r.task.text, "${r.task} text vs QH ${r.qhName}: ${r.task.text}")
        }
    }

    @Test
    fun `every shipped tier is fully pinned with unique bits`() {
        val pinned = rows.map { it.task }.toSet()
        for (region in DiaryRegion.entries) {
            val tasks = DiaryTask.of(region, DiaryTier.Easy)
            if (tasks.isEmpty()) continue
            assertTrue(pinned.containsAll(tasks), "$region Easy has unpinned tasks")
            assertEquals(tasks.size, tasks.map { it.bit }.toSet().size, "$region Easy bit collision")
        }
    }
}
