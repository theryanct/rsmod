package org.rsmod.api.combat

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** `dragonfire.tsv` against the OSRS Wiki's "Dragonfire" table, and against what it was before (#1283). */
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
     * Max hits per protection: the Wiki's, except where marked. Those are this game's numbers from
     * before, higher than the Wiki's; rsmod-backlog#1283 is about them.
     */
    private val table =
        listOf(
            Row(chromatic = 50, metallic = 50, elvarg = 70),
            Row(shield = true, chromatic = 5, metallic = 5, elvarg = 10),
            Row(prayer = true, chromatic = 10, metallic = 50, elvarg = 55),
            Row(shield = true, prayer = true, chromatic = 5, metallic = 5, elvarg = 7),
            // Elvarg: Wiki 55.
            Row(antifire = true, chromatic = 35, metallic = 35, elvarg = 49),
            // Elvarg: Wiki 7 (here lower).
            Row(shield = true, antifire = true, chromatic = 0, metallic = 0, elvarg = 0),
            // Chromatic: Wiki 0. Elvarg: Wiki 40 (here lower).
            Row(prayer = true, antifire = true, chromatic = 7, metallic = 35, elvarg = 38),
            // Elvarg: Wiki 4 (here lower).
            Row(shield = true, prayer = true, antifire = true, chromatic = 0, metallic = 0, elvarg = 0),
            Row(superAntifire = true, chromatic = 0, metallic = 0, elvarg = 0),
            Row(shield = true, superAntifire = true, chromatic = 0, metallic = 0, elvarg = 0),
            Row(prayer = true, superAntifire = true, chromatic = 0, metallic = 0, elvarg = 0),
            Row(shield = true, prayer = true, superAntifire = true, chromatic = 0, metallic = 0, elvarg = 0),
        )

    @Test
    fun `every dragon's max hits match the table, whatever the protection`() {
        val wrong = ArrayList<String>()
        for ((npc, family) in DragonfireRules.rows) {
            if (family == "kbd") continue
            for (r in table) {
                val max = DragonfireRules.maxHit(npc, r.shield, r.prayer, r.antifire, r.superAntifire)
                val want =
                    when (family) {
                        "metallic" -> r.metallic
                        "elvarg" -> r.elvarg
                        else -> r.chromatic
                    }
                if (max != want) wrong += "$npc ($family) $r: $max"
            }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    fun `only a frost dragon freezes, unless a shield with antifire or super antifire stops it`() {
        for ((npc, family) in DragonfireRules.rows) {
            val frost = family == "frost"
            assertEquals(frost, DragonfireRules.freezes(npc, shield = false, regularAntifire = false, superAntifire = false), npc)
            assertEquals(frost, DragonfireRules.freezes(npc, shield = true, regularAntifire = false, superAntifire = false), npc)
            assertEquals(frost, DragonfireRules.freezes(npc, shield = false, regularAntifire = true, superAntifire = false), npc)
            assertEquals(false, DragonfireRules.freezes(npc, shield = true, regularAntifire = true, superAntifire = false), npc)
            assertEquals(false, DragonfireRules.freezes(npc, shield = false, regularAntifire = false, superAntifire = true), npc)
        }
        assertEquals(listOf("frost_dragon"), DragonfireRules.rows.filterValues { it == "frost" }.keys.toList())
    }

    @Test
    fun `the 44 dragons from before the new ones are unchanged`() {
        val now = DragonfireRules.rows.entries.take(44).groupBy({ it.value }, { it.key })
        assertEquals(before, now)
    }

    @Test
    fun `the brutal dragons' magic has the Wiki's max hits`() {
        val wiki = mapOf("green" to 18, "blue" to 21, "red" to 22, "black" to 29)
        for ((npc, max) in BrutalDragons.magicMaxHits) {
            val colour = wiki.keys.single { "_${it}_dragon" in npc }
            assertEquals(wiki[colour], max, npc)
            assertEquals("chromatic", DragonfireRules.rows[npc], npc)
        }
    }

    private val before =
        mapOf(
            "chromatic" to
                listOf(
                    "green_dragon",
                    "green_dragon2",
                    "green_dragon3",
                    "green_dragon4",
                    "green_dragon5",
                    "blue_dragon",
                    "blue_dragon2",
                    "blue_dragon3",
                    "blue_dragon4",
                    "blue_dragon5",
                    "red_dragon",
                    "red_dragon2",
                    "red_dragon3",
                    "red_dragon4",
                    "red_dragon5",
                    "black_dragon",
                    "black_dragon2",
                    "black_dragon3",
                    "black_dragon4",
                    "black_dragon5",
                    "black_dragon_strongholdcave_1",
                    "black_dragon_strongholdcave_2",
                    "black_dragon_strongholdcave_3",
                    "blue_dragon_strongholdcave_1",
                    "blue_dragon_strongholdcave_2",
                    "blue_dragon_strongholdcave_3",
                    "blue_dragon_strongholdcave_4",
                    "blue_dragon_strongholdcave_5",
                    "green_dragon_myth_guild",
                    "green_dragon_myth_guild_2",
                ),
            "metallic" to
                listOf(
                    "bronze_dragon",
                    "bronze_dragon_strongholdcave",
                    "iron_dragon",
                    "iron_dragon_strongholdcave",
                    "steel_dragon",
                    "steel_dragon_strongholdcave",
                    "brut_mithril_dragon",
                    "adamant_dragon",
                    "rune_dragon",
                ),
            "elvarg" to
                listOf(
                    "elvarg",
                    "nzone_elvarg_normal",
                    "nzone_elvarg_hard",
                    "elvarg_alive",
                ),
            "kbd" to
                listOf(
                    "king_dragon",
                ),
        )
}
