package org.rsmod.content.bosses

import org.junit.jupiter.api.Test

/**
 * Every released boss's Wiki uniques are in its drop table (drop_tables.tsv, read the way
 * NpcDropTables reads it). Obor's club and Bryophyta's essence are their chests' 1/118 uniques,
 * rolled from the boss's own drop (Ryan 12-06: no chests/keys).
 */
class BossUniqueDropsTest {
    private val tables: Map<Int, Set<String>> by lazy {
        val text = checkNotNull(javaClass.getResourceAsStream("/org/rsmod/api/death/drop_tables.tsv")) {
            "drop_tables.tsv not on the classpath"
        }.bufferedReader().readText()
        val out = HashMap<Int, MutableSet<String>>()
        var current: MutableSet<String>? = null
        for (line in text.lines()) {
            val parts = line.split('\t')
            if (parts[0] == "table") {
                current = HashSet()
                for (id in parts[1].split(',')) out[id.trim().toInt()] = current
                continue
            }
            if (parts[0] == "shared") current = null
            val name = line.substringAfter('#', "").trim()
            if (current != null && name.isNotEmpty()) current += name
        }
        out
    }

    private fun assertUniques(npc: Int, boss: String, vararg uniques: String) {
        val table = checkNotNull(tables[npc]) { "$boss ($npc): no drop table" }
        val missing = uniques.filter { it !in table }
        check(missing.isEmpty()) { "$boss ($npc) is missing uniques $missing" }
    }

    @Test fun `obor`() = assertUniques(7416, "Obor", "hillgiant_boss_club", "hillgiant_boss_key")

    @Test fun `bryophyta`() = assertUniques(8195, "Bryophyta", "gb_moss_essence")

    @Test fun `king black dragon`() =
        assertUniques(239, "KBD", "dragon_pickaxe", "dragonfire_visage", "poh_trophydrop_kbd")

    @Test fun `kalphite queen`() =
        assertUniques(963, "KQ", "dragon_chainbody", "dragon_2h_sword", "dragon_pickaxe", "poh_trophydrop_kalphitequeen", "jar_of_sand")

    @Test fun `dagannoth rex`() = assertUniques(2267, "Rex", "berzerker_ring", "warrior_ring", "dragon_axe")

    @Test fun `dagannoth prime`() = assertUniques(2266, "Prime", "seer_ring", "mud_battlestaff", "dragon_axe")

    @Test fun `dagannoth supreme`() = assertUniques(2265, "Supreme", "ranger_ring", "dragon_axe")

    @Test fun `giant mole`() = assertUniques(5779, "Mole", "mole_claw", "mole_skin")

    @Test fun `sarachnis`() =
        assertUniques(8713, "Sarachnis", "sarachnis_cudgel", "hosdun_egg_sac_full", "jar_of_eyes")

    @Test fun `brutus`() = assertUniques(15626, "Brutus", "mooleta", "bottomless_milk_bucket", "cow_slippers")
}
