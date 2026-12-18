package org.rsmod.content.skills.thieving

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * theryanct/rsmod-backlog#578: tools/skills/thieving_to_tsv.py read the first success chart on a
 * page, which for these targets is an old, commented-out one. The rows must carry the live charts:
 * Gnome 43/175 (Wiki Gnome rev 15369307, was 33/140), Gnome woman 43/175 (rev 15238427, was
 * 33/140), Paladin 40/170 (rev 15430276, was 35/160). Gnome child has no chart of its own and uses
 * the Gnome chart as a stand-in. The rows are read from the same resources ThievingData loads
 * (ThievingData itself is internal to main).
 */
class ThievingLiveChartTest {
    @Test
    fun `pickpocket rows use the live Wiki charts, not the commented-out ones`() {
        val rows = pickpocketRows()
        val expected =
            mapOf(
                "Gnome" to listOf(43, 175),
                "Gnome woman" to listOf(43, 175),
                "Gnome child" to listOf(43, 175),
                "Paladin" to listOf(40, 170),
            )
        for ((title, chart) in expected) {
            val row = rows[title] ?: error("no pickpocket row '$title'")
            assertEquals(chart, row, "$title success chart low/high")
        }
    }

    /** Pickpocket title -> [low, high], from both thieving resources. */
    private fun pickpocketRows(): Map<String, List<Int>> =
        listOf("thieving.tsv", "thieving_extra.tsv")
            .flatMap { name ->
                val input =
                    ThievingLiveChartTest::class.java.getResourceAsStream(name)
                        ?: error("Thieving resource not found: $name")
                input.bufferedReader().use { it.readLines() }
            }
            .map { it.split('\t') }
            .filter { it[0] == "pickpocket" }
            .associate { it[1] to listOf(it[5].toInt(), it[6].toInt()) }
}
