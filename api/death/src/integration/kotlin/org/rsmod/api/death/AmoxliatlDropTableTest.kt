package org.rsmod.api.death

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.random.SequenceRandom
import org.rsmod.game.type.obj.ObjTypeList

/**
 * Amoxliatl's table in drop_tables.tsv (Wiki "Amoxliatl" drops: "two rolls on her drop table and one roll for frozen
 * tears"): every kill gives exactly one frozen tear drop (2-4 at 6/10, 5-10 at 3/10, 10-20 at 1/10) and two rolls of
 * her items at the Wiki's n/58. Rolls are fed one by one: the tears, her two item rolls, her two tertiaries.
 */
class AmoxliatlDropTableTest {
    private val lines: List<String> by lazy {
        checkNotNull(NpcDropTables::class.java.getResourceAsStream("drop_tables.tsv")) { "drop_tables.tsv not found" }
            .bufferedReader()
            .use { it.readLines() }
    }

    private fun kill(vararg rolls: Int): Pair<List<String>, Int> {
        val random = SequenceRandom()
        rolls.forEach { random.next = it }
        val drops = NpcDropTables(ObjTypeList(mutableMapOf()), random).rollObjRanges(lines, AMOXLIATL)
        return checkNotNull(drops) { "no table for $AMOXLIATL" } to random.pendingCount
    }

    @Test
    fun `each kill gives one tear drop at the Wiki's weights and two item rolls`() {
        val tiers =
            listOf(
                0 to TEARS_LOW,
                599_999 to TEARS_LOW,
                600_000 to TEARS_MID,
                899_999 to TEARS_MID,
                900_000 to TEARS_HIGH,
                999_999 to TEARS_HIGH,
            )
        for ((tearRoll, tears) in tiers) {
            // Items: the first ppm of the table is the rune mace (2/58), the next the rune pickaxe (2/58).
            val (drops, unread) = kill(tearRoll, 0, RUNE_MACE_PPM, NOTHING, NOTHING)
            assertEquals(listOf(tears, "1432:1-1", "1275:1-1"), drops, "tear roll $tearRoll")
            assertEquals(0, unread, "tear roll $tearRoll: rolls left unread")
        }
    }

    @Test
    fun `the tears are not rolled again for her second item roll`() {
        val (drops, unread) = kill(0, 0, 0, NOTHING, NOTHING)
        assertEquals(1, drops.count { it.startsWith("$FROZEN_TEAR:") }, "tears in $drops")
        assertEquals(0, unread)
    }

    private companion object {
        const val AMOXLIATL = 13685
        const val FROZEN_TEAR = 29895
        const val TEARS_LOW = "29895:2-4"
        const val TEARS_MID = "29895:5-10"
        const val TEARS_HIGH = "29895:10-20"
        /** 2/58 in parts per million (rounded down, as NpcDropTables does). */
        const val RUNE_MACE_PPM = 2_000_000 / 58
        /** Above every tertiary's chance (pendant 1/25, temotli 1/100). */
        const val NOTHING = 999_999
    }
}
