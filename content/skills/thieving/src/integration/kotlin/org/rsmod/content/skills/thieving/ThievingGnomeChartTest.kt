package org.rsmod.content.skills.thieving

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * theryanct/rsmod-backlog#578: the Wiki Gnome pickpocket chart is low 43 / high 175 (Gnome page
 * rev 15369307; Gnome woman page rev 15238427 gives the same; the old 33/140 chart is commented
 * out on both and the generator had read it). Gnome child has no chart of its own and uses the
 * Gnome chart as a stand-in. The rows are read from the same resources ThievingData loads
 * (ThievingData itself is internal to main).
 */
class ThievingGnomeChartTest {
    @Test
    fun `Gnome, Gnome woman and Gnome child pickpocket with the Wiki Gnome chart 43 of 175`() {
        val rows = pickpocketRows()
        for (title in listOf("Gnome", "Gnome woman", "Gnome child")) {
            val row = rows[title] ?: error("no pickpocket row '$title'")
            assertEquals(listOf(43, 175), row, "$title success chart low/high")
        }
    }

    /** Pickpocket title -> [low, high], from both thieving resources. */
    private fun pickpocketRows(): Map<String, List<Int>> =
        listOf("thieving.tsv", "thieving_extra.tsv")
            .flatMap { name ->
                val input =
                    ThievingGnomeChartTest::class.java.getResourceAsStream(name)
                        ?: error("Thieving resource not found: $name")
                input.bufferedReader().use { it.readLines() }
            }
            .map { it.split('\t') }
            .filter { it[0] == "pickpocket" }
            .associate { it[1] to listOf(it[5].toInt(), it[6].toInt()) }
}
