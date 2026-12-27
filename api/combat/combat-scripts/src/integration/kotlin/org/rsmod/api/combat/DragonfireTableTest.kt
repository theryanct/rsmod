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
        // Vorkath has no row: his spec names his fire and his own anim (the table's npcs breathe with the shared one).
        // Dragon Slayer II's battle adds ds2_red_dragon and ds2_brut_green_dragon (chromatic), ds2_iron_dragon (metallic);
        // its grand ship ds2_green, ds2_blue, ds2_black and ds2_brut_red (chromatic), ds2_steel (metallic);
        // its second wave ds2_mithril, ds2_adamant and ds2_rune (metallic).
        assertEquals(mapOf("chromatic" to 36, "metallic" to 14, "elvarg" to 4, "kbd" to 1), count)
        assertEquals(false, "vorkath" in DragonfireRules.rows)
        assertEquals(true, DragonfireRules.breathesFamily("vorkath"))
        val elvarg = DragonfireRules.rows.filterValues { it == "elvarg" }.keys.toList()
        assertEquals(listOf("elvarg", "nzone_elvarg_normal", "nzone_elvarg_hard", "elvarg_alive"), elvarg)
    }

    /** A dragonfire.tsv row naming the vorkath family is refused at load (his spec names it, with his own anim). */
    @Test
    fun `a table row naming vorkath is refused`() {
        val refused = DragonfireRules.rowProblem("some_dragon", "vorkath")
        assertEquals(true, refused?.contains("named by a boss spec"), "refusal: $refused")
        assertEquals(true, DragonfireRules.rowProblem("some_dragon", "nofamily")?.contains("unknown family"))
        assertEquals(null, DragonfireRules.rowProblem("some_dragon", "chromatic"))
    }

    /**
     * Wiki "Dragonfire/Vorkath", every row: shield, wyvern shield, Protect from Magic, antifire, super antifire, and the
     * max hit for a player who failed the accuracy roll and one who won it.
     */
    @Test
    fun `vorkath's fire has the Wiki's max hits`() {
        data class V(val shield: Boolean, val wyvern: Boolean, val prayer: Boolean, val anti: Boolean, val superAnti: Boolean, val failed: Int, val won: Int)
        val rows =
            listOf(
                V(false, false, false, false, false, 80, 50),
                V(false, false, false, true, false, 70, 40),
                V(false, false, false, false, true, 60, 30),
                V(false, false, true, false, false, 30, 30),
                V(false, true, false, false, false, 25, 25),
                V(true, false, false, false, false, 20, 20),
                V(false, true, true, false, false, 25, 25),
                V(true, false, true, false, false, 20, 20),
                V(false, false, true, true, false, 20, 20),
                V(false, true, false, true, false, 15, 15),
                V(false, true, true, true, false, 15, 15),
                V(true, false, false, true, false, 10, 10),
                V(true, false, true, true, false, 10, 10),
                V(false, false, true, false, true, 10, 10),
                V(false, true, false, false, true, 5, 5),
                V(false, true, true, false, true, 5, 5),
                V(true, false, false, false, true, 0, 0),
                V(true, false, true, false, true, 0, 0),
            )
        val wrong =
            rows.flatMap { r ->
                listOf(false to r.failed, true to r.won).mapNotNull { (resisted, want) ->
                    val max = VorkathFire.maxHit(r.shield, r.wyvern, r.prayer, r.anti, r.superAnti, resisted)
                    if (max == want) null else "$r resisted=$resisted: $max"
                }
            }
        assertEquals(emptyList<String>(), wrong)
        // The template reads the unprotected max (failed roll) as the attack's max_hit.
        assertEquals(80, DragonfireRules.familyMaxHit("vorkath", shield = false, prayer = false, regularAntifire = false, superAntifire = false))
    }

    /**
     * Dragon Slayer II's Vorkath (vorkath_quest): his table no higher than his quest Infobox's 72; the protected numbers
     * the quest's page gives (antifire and Protect from Magic 20, antifire and a shield 10, a super antifire and the prayer
     * 10, a super antifire and a shield 0) are the table's. A row naming the family is refused, as for vorkath.
     */
    @Test
    fun `the quest vorkath family is his table capped at 72`() {
        fun max(shield: Boolean, prayer: Boolean, anti: Boolean, superAnti: Boolean) =
            DragonfireRules.familyMaxHit("vorkath_quest", shield = shield, prayer = prayer, regularAntifire = anti, superAntifire = superAnti)
        assertEquals(72, max(shield = false, prayer = false, anti = false, superAnti = false))
        assertEquals(20, max(shield = false, prayer = true, anti = true, superAnti = false))
        assertEquals(10, max(shield = true, prayer = false, anti = true, superAnti = false))
        assertEquals(10, max(shield = false, prayer = true, anti = false, superAnti = true))
        assertEquals(0, max(shield = true, prayer = false, anti = false, superAnti = true))
        assertEquals(true, DragonfireRules.rowProblem("some_dragon", "vorkath_quest")?.contains("named by a boss spec"))
    }

    /**
     * Galvek (Wiki "Dragonfire/Galvek", every row): without a shield by the roll (failed / resisted) 121 (the infobox) / 42, antifire 51/27,
     * super antifire 46/22; an ancient wyvern shield 24, 9, 4 and an anti-dragon shield 18, 3, 0 whatever the roll. No
     * prayer rows: Protect from Magic takes nothing off. A row naming the family is refused.
     */
    @Test
    fun `the galvek family is his own table`() {
        val rows =
            listOf(
                listOf(false, false, false, false) to (121 to 42),
                listOf(false, false, true, false) to (51 to 27),
                listOf(false, false, false, true) to (46 to 22),
                listOf(false, true, false, false) to (24 to 24),
                listOf(true, false, false, false) to (18 to 18),
                listOf(false, true, true, false) to (9 to 9),
                listOf(false, true, false, true) to (4 to 4),
                listOf(true, false, true, false) to (3 to 3),
                listOf(true, false, false, true) to (0 to 0),
            )
        for ((flags, hits) in rows) {
            val (shield, wyvern, anti, superAnti) = flags
            assertEquals(hits.first, GalvekFire.maxHit(shield, wyvern, anti, superAnti, resisted = false), "failed roll $flags")
            assertEquals(hits.second, GalvekFire.maxHit(shield, wyvern, anti, superAnti, resisted = true), "resisted $flags")
        }
        assertEquals(121, DragonfireRules.familyMaxHit("galvek", shield = false, prayer = true, regularAntifire = false, superAntifire = false))
        assertEquals(true, DragonfireRules.breathesFamily("galvek"))
        assertEquals(true, DragonfireRules.rowProblem("some_dragon", "galvek")?.contains("named by a boss spec"))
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
