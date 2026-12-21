package org.rsmod.api.combat

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Every dragon's highest hit per protection. The King Black Dragon's breaths are in [KbdDragonfireTest]. */
class DragonfireTableTest {
    private data class Row(
        val shield: Boolean = false,
        val prayer: Boolean = false,
        val antifire: Boolean = false,
        val superAntifire: Boolean = false,
        val chromatic: Int,
        val metallic: Int,
        val elvarg: Int,
    )

    /**
     * Elvarg: the Wiki's table "Dragonfire/Elvarg". The other two are this game's numbers as they were before Elvarg's changed,
     * and two of them aren't the Wiki's: rsmod-backlog#1283 is about those.
     */
    private val table =
        listOf(
            Row(chromatic = 50, metallic = 50, elvarg = 70),
            Row(shield = true, chromatic = 5, metallic = 5, elvarg = 10),
            Row(prayer = true, chromatic = 10, metallic = 50, elvarg = 55),
            Row(shield = true, prayer = true, chromatic = 5, metallic = 5, elvarg = 7),
            Row(antifire = true, chromatic = 35, metallic = 35, elvarg = 55),
            Row(shield = true, antifire = true, chromatic = 0, metallic = 0, elvarg = 7),
            Row(prayer = true, antifire = true, chromatic = 7, metallic = 35, elvarg = 40),
            Row(shield = true, prayer = true, antifire = true, chromatic = 0, metallic = 0, elvarg = 4),
            Row(superAntifire = true, chromatic = 0, metallic = 0, elvarg = 0),
            Row(shield = true, superAntifire = true, chromatic = 0, metallic = 0, elvarg = 0),
            Row(prayer = true, superAntifire = true, chromatic = 0, metallic = 0, elvarg = 0),
            Row(shield = true, prayer = true, superAntifire = true, chromatic = 0, metallic = 0, elvarg = 0),
        )

    @Test fun `elvarg's fire has the Wiki's max hits`() = matches("elvarg") { it.elvarg }

    @Test fun `the chromatic dragons' fire is as before`() = matches("chromatic") { it.chromatic }

    @Test fun `the metallic dragons' fire is as before`() = matches("metallic") { it.metallic }

    @Test
    fun `the same dragons breathe fire as before`() {
        val count = DragonfireRules.rows.values.groupingBy { it }.eachCount()
        assertEquals(mapOf("chromatic" to 30, "metallic" to 9, "elvarg" to 4, "kbd" to 1), count)
        val elvarg = DragonfireRules.rows.filterValues { it == "elvarg" }.keys.toList()
        assertEquals(listOf("elvarg", "nzone_elvarg_normal", "nzone_elvarg_hard", "elvarg_alive"), elvarg)
    }

    private fun matches(family: String, expected: (Row) -> Int) {
        val npcs = DragonfireRules.rows.filterValues { it == family }.keys
        val wrong =
            npcs.flatMap { npc ->
                table.mapNotNull { row ->
                    val max = DragonfireRules.maxHit(npc, row.shield, row.prayer, row.antifire, row.superAntifire)
                    if (max == expected(row)) null else "$npc, $row: $max"
                }
            }
        assertEquals(emptyList<String>(), wrong)
    }
}
