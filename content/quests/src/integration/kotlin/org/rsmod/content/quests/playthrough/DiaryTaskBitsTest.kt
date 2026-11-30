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
