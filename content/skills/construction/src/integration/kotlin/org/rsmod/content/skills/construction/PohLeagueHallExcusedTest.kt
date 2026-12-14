package org.rsmod.content.skills.construction

import java.io.File
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState

/**
 * The League hall is out of scope, Ryan 12-13: its build spaces (the cache's poh_leaguehall_ hotspot
 * locs, op5 Build) are excused in the C1 op coverage allow list (tools/quest-check/op_coverage_allow.tsv:
 * kind, base, op, label, reason; any square), not bound and not left in the shrink-only baseline.
 */
class PohLeagueHallExcusedTest {
    @Test
    fun GameTestState.`league hall build spaces are excused, not bound`() = runBasicGameTest {
        val spaces =
            cacheTypes.locs.types.values.filter { type ->
                type.internalName?.startsWith("poh_leaguehall_") == true &&
                    type.op.any { it.equals("Build", ignoreCase = true) }
            }
        assertTrue(spaces.size == LEAGUE_HALL_SPACES) {
            "league hall build spaces ${spaces.map { it.internalName }}"
        }
        val allow = rows("tools/quest-check/op_coverage_allow.tsv")
        val baseline = rows("tools/quest-check/op_coverage_baseline.tsv")
        val spots =
            checkNotNull(PohLeagueHallExcusedTest::class.java.getResourceAsStream("poh_rooms.tsv"))
                .bufferedReader()
                .readLines()
                .map { it.split('\t') }
                .filter { it[0] == "spot" && it.getOrNull(2).orEmpty().startsWith("poh_leaguehall_") }
        assertTrue(spots.isEmpty()) { "league hall spaces bound as build spots: $spots" }
        for (type in spaces) {
            val slot = type.op.indexOfFirst { it.equals(BUILD, ignoreCase = true) } + 1
            val op = "op$slot"
            val key = listOf("loc", type.id.toString(), op, BUILD)
            val row = allow.firstOrNull { it.take(4) == key }
            assertTrue(row != null && row.getOrNull(4).orEmpty().startsWith(REASON)) {
                "${type.internalName} (${type.id} $op): allow row $row, want a reason starting $REASON"
            }
            val left = baseline.filter { it.getOrNull(1) == type.id.toString() }
            assertTrue(left.isEmpty()) { "${type.internalName} still baselined: $left" }
        }
    }

    /** Data rows of a repo file (the repo root found from the working directory up). */
    private fun rows(path: String): List<List<String>> {
        val root =
            generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                .firstOrNull { File(it, "tools/quest-check").isDirectory }
                ?: error("no repo root above ${System.getProperty("user.dir")}")
        val file = File(root, path)
        assertTrue(file.isFile) { "missing $file" }
        return file.readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t') }
    }

    private companion object {
        /** Cache locs 41024-41034 (dump.loc): pedestals 1-3, trophy case, banner / outfit stands, statue, three rugs, scroll. */
        const val LEAGUE_HALL_SPACES = 11
        const val REASON = "out of scope, Ryan 12-13"
        const val BUILD = "Build"
    }
}
