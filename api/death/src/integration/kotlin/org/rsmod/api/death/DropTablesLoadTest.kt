package org.rsmod.api.death

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.random.FixedRandom
import org.rsmod.game.type.obj.ObjTypeList

/**
 * The real drop_tables.tsv and clue_drops.tsv through their own loaders, as the server reads them at the first kill
 * (both load lazily, so a server start never sees them): every table loads (alwaysref to a known, non-empty shared
 * table; rolls from 1; no unknown line) and every npc's table and clue chances roll once. tools/ci/table_rows.tsv
 * lists this class as the whole-table test of both files: a new row picks it.
 */
class DropTablesLoadTest {
    private fun lines(name: String): List<String> =
        checkNotNull(NpcDropTables::class.java.getResourceAsStream(name)) { "$name not found" }.bufferedReader().use { it.readLines() }

    /** The npc ids of the file's rows whose first cell is [kind] (the ids in cell [cell]). */
    private fun ids(name: String, kind: String, cell: Int): Set<Int> =
        lines(name)
            .map { it.substringBefore('#').trim().split('\t').map(String::trim) }
            .filter { it[0] == kind }
            .flatMap { it[cell].split(',').map(String::toInt) }
            .toSet()

    @Test
    fun `every drop table loads through NpcDropTables and rolls once`() {
        val tables = NpcDropTables(ObjTypeList(mutableMapOf()), FixedRandom(0))
        val npcs = ids("drop_tables.tsv", "table", 1)
        check(npcs.isNotEmpty()) { "no table rows read" }
        val missing = npcs.filterNot { tables.hasTable(it) }
        check(missing.isEmpty()) { "tables the loader doesn't have: $missing" }
        val lines = lines("drop_tables.tsv")
        for (npc in npcs) checkNotNull(tables.rollObjIds(lines, npc)) { "npc $npc: no table to roll" }
    }

    @Test
    fun `every clue chance loads through ClueDrops and rolls once`() {
        val npcs = ids("clue_drops.tsv", "clue", 2)
        check(npcs.isNotEmpty()) { "no clue rows read" }
        val before = ClueDrops.resolver
        ClueDrops.resolver = ClueDrops.Resolver { _, _ -> null }
        try {
            val clues = ClueDrops(FixedRandom(0))
            val hero = org.rsmod.game.entity.Player()
            for (npc in npcs) clues.roll(npc, hero)
        } finally {
            ClueDrops.resolver = before
        }
    }
}
