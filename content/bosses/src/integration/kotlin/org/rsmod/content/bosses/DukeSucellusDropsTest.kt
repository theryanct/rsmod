package org.rsmod.content.bosses

import java.math.BigInteger
import org.junit.jupiter.api.Test

/**
 * Duke Sucellus's drops (npc 12191) as the drop files hold them: his main roll and each shared table it reaches add up
 * to exactly one, and every supply row, standard row and clue row is pinned to the Wiki's value (OSRS Wiki "Duke
 * Sucellus", Drops) by object, amount, noted and parts per million. The standard table's Wiki weights add up to 78
 * hundredths, so a Wiki 1/100 row is 1/78 of that table. Known differences are listed in drop_tables.tsv by his table
 * and in rsmod-backlog#1510: supplies one of three, clues four 1/160 rolls. The chain's slots and his uniques are pinned
 * with his fight (DropTableWeightsTest).
 */
class DukeSucellusDropsTest {
    @Test
    fun `his main roll and every table it reaches add up to one`() {
        val blocks = blocks()
        val duke = checkNotNull(blocks["table 12191"]) { "no table for 12191" }
        check(isOne(duke)) { "his main roll does not add up to one: $duke" }
        for (ref in duke.filter { it[0] == "sharedref" }.map { it[1].trim() }) {
            val shared = checkNotNull(blocks["shared $ref"]) { "no shared table $ref" }
            check(shared.all { it[0] == "main" } && isOne(shared)) { "shared $ref does not add up to one: $shared" }
        }
    }

    @Test
    fun `his supply rows are the wiki's three, one of them per supply roll`() {
        val got = rows(blocks(), "shared dukesupply")
        check(got == SUPPLIES) { "his supply rows are $got, pinned $SUPPLIES" }
    }

    @Test
    fun `his standard rows are the wiki's 24 at their weights of 78`() {
        val got = rows(blocks(), "shared dukestandard")
        val want = STANDARD.map { (row, _) -> row }
        check(got == want) { "his standard rows are $got, pinned $want" }
        check(STANDARD.sumOf { it.second } == WIKI_SUM) { "the Wiki weights add up to ${STANDARD.sumOf { it.second }}" }
        for ((row, hundredths) in STANDARD) {
            val ppm = row.last().toLong()
            val exact = hundredths * PPM.toDouble() / WIKI_SUM
            check(kotlin.math.abs(ppm - exact) <= 1.0) { "${row[0]}: $ppm ppm, the Wiki's $hundredths/$WIKI_SUM is $exact" }
        }
    }

    @Test
    fun `his clues are four rolls of 1 in 160`() {
        val text = resource("clue_drops.tsv")
        val got =
            text.lines()
                .map { it.substringBefore('#').trim().split('\t').map(String::trim) }
                .filter { it[0] == "clue" && "12191" in it[2].split(',') }
                .map { listOf(it[1], it[3], it[4]) }
        check(got == CLUES) { "his clue rows are $got, pinned $CLUES" }
    }

    private fun resource(name: String): String =
        checkNotNull(javaClass.getResourceAsStream("/org/rsmod/api/death/$name")) { "$name not on the classpath" }
            .bufferedReader()
            .readText()

    /** "table <npc>" / "shared <name>" -> its rows (the columns before a comment). */
    private fun blocks(): Map<String, List<List<String>>> {
        val blocks = LinkedHashMap<String, MutableList<List<String>>>()
        var current: String? = null
        for (raw in resource("drop_tables.tsv").lines()) {
            val parts = raw.substringBefore('#').trimEnd().split('\t')
            when (parts[0]) {
                "table", "shared" -> current = "${parts[0]} ${parts[1].trim()}".also { blocks[it] = ArrayList() }
                "main", "sharedref", "tertiary", "always", "alwaysref" -> current?.let { blocks.getValue(it) += parts }
            }
        }
        return blocks
    }

    /** A shared table's rows: obj, min, max, noted, ppm (every denominator one million). */
    private fun rows(blocks: Map<String, List<List<String>>>, key: String): List<List<String>> {
        val rows = checkNotNull(blocks[key]) { "no $key" }
        check(rows.all { it[0] == "main" && it[6].trim() == "$PPM" }) { "$key: rows not main of $PPM: $rows" }
        return rows.map { r -> listOf(r[1], r[2], r[3], r[4], r[5]).map(String::trim) }
    }

    private fun isOne(rows: List<List<String>>): Boolean {
        var num = BigInteger.ZERO
        var den = BigInteger.ONE
        for (row in rows) {
            val (n, d) = if (row[0] == "sharedref") row[2] to row[3] else row[5] to row[6]
            val rn = n.trim().toBigInteger()
            val rd = d.trim().toBigInteger()
            num = num * rd + rn * den
            den *= rd
        }
        return num == den
    }

    private companion object {
        const val PPM = 1_000_000
        const val WIKI_SUM = 78

        /** Pineapple pizza 3-4, prayer potion(3), super combat potion(2): one of the three, 1/3 each. */
        val SUPPLIES =
            listOf(
                listOf("2301", "3", "4", "0", "333334"),
                listOf("139", "1", "1", "0", "333333"),
                listOf("12699", "1", "1", "0", "333333"),
            )

        /** The Wiki's standard table, normal-kill amounts: obj, min, max, noted, ppm; then its weight in hundredths. */
        val STANDARD =
            listOf(
                listOf("1103", "11", "11", "1", "12821") to 1,
                listOf("1109", "5", "5", "1", "12821") to 1,
                listOf("1111", "6", "6", "1", "12821") to 1,
                listOf("4087", "5", "5", "0", "12821") to 1,
                listOf("7936", "200", "200", "1", "12821") to 1,
                listOf("440", "63", "63", "1", "12821") to 1,
                listOf("453", "216", "216", "1", "102564") to 8,
                listOf("447", "33", "33", "1", "12820") to 1,
                listOf("449", "75", "75", "1", "102564") to 8,
                listOf("451", "30", "30", "1", "25641") to 2,
                listOf("1607", "28", "28", "1", "12820") to 1,
                listOf("1605", "28", "28", "1", "12820") to 1,
                listOf("1603", "28", "28", "1", "12820") to 1,
                listOf("1619", "41", "41", "1", "64103") to 5,
                listOf("1617", "41", "41", "1", "64103") to 5,
                listOf("2349", "63", "63", "1", "12820") to 1,
                listOf("11237", "166", "166", "0", "25641") to 2,
                listOf("19580", "60", "60", "0", "102564") to 8,
                listOf("19582", "60", "60", "0", "102564") to 8,
                listOf("395", "200", "200", "1", "12820") to 1,
                listOf("556", "200", "200", "0", "12820") to 1,
                listOf("4695", "100", "100", "0", "102564") to 8,
                listOf("562", "100", "100", "0", "115385") to 9,
                listOf("566", "666", "666", "0", "25641") to 2,
            )

        /** Tier, numerator, denominator: easy, medium, hard and elite, 1/160 each (Wiki DropsLineClue). */
        val CLUES =
            listOf(
                listOf("easy", "1", "160"),
                listOf("medium", "1", "160"),
                listOf("hard", "1", "160"),
                listOf("elite", "1", "160"),
            )
    }
}
