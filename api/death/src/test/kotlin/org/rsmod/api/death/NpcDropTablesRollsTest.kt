package org.rsmod.api.death

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.random.FixedRandom
import org.rsmod.game.type.obj.ObjTypeList

/** The Wiki's `rolls=N` (drop_tables.tsv `rolls N`): the main table is rolled N times per kill. */
class NpcDropTablesRollsTest {
    private val tables = NpcDropTables(ObjTypeList(mutableMapOf()), FixedRandom(0))

    private fun table(vararg lines: String): NpcDropTables.DropTable {
        val data = NpcDropTables.DropData.parse(lines.toList())
        return data.byNpc.getValue(1)
    }

    @Test
    fun `a table without a rolls line rolls the main table once`() {
        val table = table("table\t1", "always\t100\t1\t1\t0", "main\t200\t1\t1\t0\t1\t2")
        val drops = tables.rollEntries(table)
        assertEquals(listOf(100, 200), drops.map { it.obj })
    }

    @Test
    fun `a rolls 2 table rolls the main table twice and the always drops once`() {
        val table = table("table\t1", "rolls\t2", "always\t100\t1\t1\t0", "main\t200\t1\t1\t0\t1\t2")
        val drops = tables.rollEntries(table)
        assertEquals(listOf(100, 200, 200), drops.map { it.obj })
    }

    @Test
    fun `tertiary drops are rolled once whatever the rolls`() {
        val table = table("table\t1", "rolls\t3", "main\t200\t1\t1\t0\t1\t2", "tertiary\t300\t1\t1\t0\t1\t1")
        val drops = tables.rollEntries(table)
        assertEquals(listOf(200, 200, 200, 300), drops.map { it.obj })
    }

    @Test
    fun `rolls applies to the table it follows only`() {
        val data =
            NpcDropTables.DropData.parse(
                listOf("table\t1", "rolls\t2", "main\t200\t1\t1\t0\t1\t2", "table\t2", "main\t200\t1\t1\t0\t1\t2")
            )
        assertEquals(2, data.byNpc.getValue(1).rolls)
        assertEquals(1, data.byNpc.getValue(2).rolls)
    }
}
