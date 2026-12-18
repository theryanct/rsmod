package org.rsmod.api.death

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.random.FixedRandom
import org.rsmod.api.testing.random.SequenceRandom
import org.rsmod.game.type.obj.ObjTypeList

/** The Wiki's `rolls=N` (drop_tables.tsv `rolls N`): the main table is rolled N times per kill. */
class NpcDropTablesRollsTest {
    private val tables = NpcDropTables(ObjTypeList(mutableMapOf()), FixedRandom(0))

    private fun roll(vararg lines: String): List<Int> = checkNotNull(tables.rollObjIds(lines.toList(), 1))

    @Test
    fun `a table without a rolls line rolls the main table once`() {
        val drops = roll("table\t1", "always\t100\t1\t1\t0", "main\t200\t1\t1\t0\t1\t2")
        assertEquals(listOf(100, 200), drops)
    }

    @Test
    fun `a rolls 2 table rolls the main table twice and the always drops once`() {
        val drops = roll("table\t1", "rolls\t2", "always\t100\t1\t1\t0", "main\t200\t1\t1\t0\t1\t2")
        assertEquals(listOf(100, 200, 200), drops)
    }

    @Test
    fun `tertiary drops are rolled once whatever the rolls`() {
        val drops = roll("table\t1", "rolls\t3", "main\t200\t1\t1\t0\t1\t2", "tertiary\t300\t1\t1\t0\t1\t1")
        assertEquals(listOf(200, 200, 200, 300), drops)
    }

    @Test
    fun `rolls applies to the table it follows only`() {
        val lines = arrayOf("table\t1", "rolls\t2", "main\t200\t1\t1\t0\t1\t2", "table\t2", "main\t200\t1\t1\t0\t1\t2")
        assertEquals(listOf(200, 200), checkNotNull(tables.rollObjIds(lines.toList(), 1)))
        assertEquals(listOf(200), checkNotNull(tables.rollObjIds(lines.toList(), 2)))
    }

    // Per-line rolls (backlog #1168): a trailing column on a main/sharedref/tertiary line is that
    // line's own Wiki DropsLine rolls=N. Rolls are fed one by one so each main roll is pinned.

    private fun rollSeq(lines: List<String>, vararg rolls: Int): Pair<List<Int>, Int> {
        val random = SequenceRandom()
        rolls.forEach { random.next = it }
        val drops = NpcDropTables(ObjTypeList(mutableMapOf()), random).rollObjIds(lines, 1)
        return checkNotNull(drops) to random.pendingCount
    }

    @Test
    fun `a rolls 3 line is rolled three times independently`() {
        val lines = listOf("table\t1", "main\t200\t1\t1\t0\t1\t2\t3", "main\t300\t1\t1\t0\t1\t2")
        // Three main rolls, each landing on the rolls=3 line.
        val (drops, unread) = rollSeq(lines, 0, 0, 0)
        assertEquals(listOf(200, 200, 200), drops)
        assertEquals(0, unread)
    }

    @Test
    fun `in a mixed table the other lines are rolled once`() {
        // 200 has rolls=3 at 1/4 (ppm 0..249999); 300 has no rolls column, 1/4 (250000..499999).
        val lines = listOf("table\t1", "main\t200\t1\t1\t0\t1\t4\t3", "main\t300\t1\t1\t0\t1\t4")
        // Roll 1 lands on 300; roll 2 lands on 300 again, which has used its one roll: nothing;
        // roll 3 lands on 200.
        val (drops, unread) = rollSeq(lines, 300_000, 300_000, 0)
        assertEquals(listOf(300, 200), drops)
        assertEquals(0, unread)
    }

    @Test
    fun `a tertiary line with rolls 3 is rolled three times`() {
        val lines = listOf("table\t1", "tertiary\t400\t1\t1\t0\t1\t2\t3")
        val (drops, unread) = rollSeq(lines, 0, 600_000, 0)
        assertEquals(listOf(400, 400), drops)
        assertEquals(0, unread)
    }
}
