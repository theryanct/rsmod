package org.rsmod.content.skills.construction

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState

/**
 * Study telescope space (Wiki "Telescope space"): oak (44, 121 xp), teak (64, 181 xp) and mahogany
 * (84, 281 xp) telescopes, two planks of their wood and a molten glass, each building its
 * poh_telescope loc, with its flatpack. Observing is the Shooting Stars engine's (mining module).
 */
@Execution(ExecutionMode.SAME_THREAD)
class PohTelescopeTest {
    @Test
    fun GameTestState.`the study builds all three telescopes`() =
        runGameTest {
            // ConstructionData is internal to main: read its generated rows directly.
            val rows =
                checkNotNull(PohTelescopeTest::class.java.getResourceAsStream("poh_rooms.tsv"))
                    .bufferedReader()
                    .readLines()
                    .map { it.split('\t') }
                    .filter { it[0] == "option" && it[1] == "study" && it[2] == "5" }
                    .sortedBy { it[3].toInt() }
            val expected =
                listOf(
                    Triple(44, 121.0, "plank_oak"),
                    Triple(64, 181.0, "plank_teak"),
                    Triple(84, 281.0, "plank_mahogany"),
                )
            assertTrue(rows.size == 3) { "telescope rows ${rows.map { it[4] }}" }
            for ((index, row) in rows.withIndex()) {
                val (level, xp, plank) = expected[index]
                val tier = index + 1
                assertTrue(row[3].toInt() == tier && row[5].toInt() == level && row[6].toDouble() == xp) { "row $row" }
                assertTrue(row[7] == "$plank:2,molten_glass:1") { "materials $row" }
                assertTrue(row[10] == "=poh_telescope_$tier") { "loc $row" }
                assertTrue(row[11] == "poh_flatpack_telescope$tier") { "flatpack $row" }
                val loc = cacheTypes.locs.types.values.first { it.internalName == "poh_telescope_$tier" }
                assertTrue(loc.op.any { it.equals("Observe", ignoreCase = true) }) { "ops ${loc.op.toList()}" }
            }
        }
}
