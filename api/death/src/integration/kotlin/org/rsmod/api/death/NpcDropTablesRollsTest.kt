package org.rsmod.api.death

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.assertThrows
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

    // alwaysref (Amoxliatl's frozen tears): a shared table rolled exactly once on every roll of the table.

    private val tears = listOf("shared\ttears", "main\t900\t1\t1\t0\t1\t2", "main\t901\t1\t1\t0\t1\t2")

    @Test
    fun `an alwaysref table is rolled once even when the main table is rolled twice`() {
        val lines = tears + listOf("table\t1", "alwaysref\ttears", "main\t200\t1\t1\t0\t1\t1\t2")
        // The tears roll (onto 901), then the two main passes.
        val (drops, unread) = rollSeq(lines, 600_000, 0, 0)
        assertEquals(listOf(901, 200, 200), drops)
        assertEquals(0, unread)
    }

    @Test
    fun `an alwaysref table is rolled once under a table-level rolls 2 too`() {
        val lines = tears + listOf("table\t1", "rolls\t2", "alwaysref\ttears", "main\t200\t1\t1\t0\t1\t1")
        val (drops, unread) = rollSeq(lines, 0, 0, 0)
        assertEquals(listOf(900, 200, 200), drops)
        assertEquals(0, unread)
    }

    @Test
    fun `a table without alwaysref draws the same random numbers as before`() {
        // Strictly additive: the same lines with and without a shared block elsewhere draw alike.
        val plain = listOf("table\t1", "always\t100\t1\t1\t0", "main\t200\t1\t1\t0\t1\t2\t2", "tertiary\t300\t1\t1\t0\t1\t2")
        val withShared = tears + plain
        for (lines in listOf(plain, withShared)) {
            val (drops, unread) = rollSeq(lines, 0, 0, 0, 123)
            assertEquals(listOf(100, 200, 200, 300), drops)
            assertEquals(1, unread)
        }
    }

    @Test
    fun `an alwaysref to an unknown shared table is refused at load`() {
        assertThrows<IllegalArgumentException> { roll("table\t1", "alwaysref\tnope", "main\t200\t1\t1\t0\t1\t2") }
    }

    @Test
    fun `an alwaysref to an empty shared table is refused at load`() {
        assertThrows<IllegalArgumentException> { roll("shared\tempty", "table\t1", "alwaysref\tempty") }
    }

    @Test
    fun `an alwaysref outside a table is refused at load`() {
        assertThrows<IllegalArgumentException> { roll("shared\ttears", "alwaysref\ttears", "main\t900\t1\t1\t0\t1\t2") }
    }

    // `with` (rsmod-backlog#1617): another item on the item slot right above it, given on the same roll (a Wiki page's
    // "always dropped together", K'ril Tsutsaroth's super attack and super strength).

    @Test
    fun `a with line comes with its slot on the same roll, and only with it`() {
        val lines = listOf("table\t1", "main\t200\t1\t1\t0\t1\t4", "with\t201\t1\t1\t0", "main\t300\t1\t1\t0\t1\t4")
        // One roll each: on the pair (0), then on the other slot (300_000), then on nothing (600_000).
        assertEquals(listOf(200, 201), rollSeq(lines, 0).first)
        assertEquals(listOf(300), rollSeq(lines, 300_000).first)
        assertEquals(emptyList<Int>(), rollSeq(lines, 600_000).first)
    }

    @Test
    fun `a with line takes no share of the roll`() {
        // The pair's 1/4 and the next slot's 1/4: 250_000 lands on 300 whether the with line is there or not.
        val lines = listOf("table\t1", "main\t200\t1\t1\t0\t1\t4", "with\t201\t1\t1\t0", "main\t300\t1\t1\t0\t1\t4")
        assertEquals(listOf(300), rollSeq(lines, 250_000).first)
    }

    @Test
    fun `a with line with no item slot right above it is refused at load`() {
        assertThrows<IllegalArgumentException> { roll("table\t1", "with\t201\t1\t1\t0") }
        assertThrows<IllegalArgumentException> { roll("table\t1", "always\t100\t1\t1\t0", "with\t201\t1\t1\t0") }
        assertThrows<IllegalArgumentException> {
            roll("table\t1", "main\t200\t1\t1\t0\t1\t2", "tertiary\t300\t1\t1\t0\t1\t2", "with\t201\t1\t1\t0")
        }
        assertThrows<IllegalArgumentException> {
            roll("table\t2", "main\t200\t1\t1\t0\t1\t2", "table\t1", "with\t201\t1\t1\t0", "main\t300\t1\t1\t0\t1\t2")
        }
    }

    @Test
    fun `a shared table's one slot with two with lines gives all three when the table is hit`() {
        // Duke Sucellus's supplies: "These supplies are all dropped together."
        val lines =
            listOf(
                "shared\tsupply",
                "main\t500\t3\t4\t0\t1\t1",
                "with\t501\t1\t1\t0",
                "with\t502\t1\t1\t0",
                "table\t1",
                "sharedref\tsupply\t1\t5",
                "main\t200\t1\t1\t0\t4\t5",
            )
        // The table roll lands on the supply reference (0), then its one slot (0).
        assertEquals(listOf(500, 501, 502), rollSeq(lines, 0, 0).first)
        assertEquals(listOf(200), rollSeq(lines, 500_000).first)
    }

    @Test
    fun `a with line under a shared table reference is refused at load`() {
        assertThrows<IllegalArgumentException> { roll("table\t1", "sharedref\trdt\t1\t2", "with\t201\t1\t1\t0") }
    }
}
