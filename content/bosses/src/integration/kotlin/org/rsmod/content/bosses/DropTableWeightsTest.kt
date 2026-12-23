package org.rsmod.content.bosses

import java.math.BigInteger
import org.junit.jupiter.api.Test

/**
 * Every drop table's main roll (main + sharedref rows) sums to at most 1: an over-full table would
 * make its last slots unreachable. Hand-added boss tables (Chaos Fanatic's Wiki 133/128) must be
 * scaled the way tools/drop-tables/wiki_drops_to_tsv.py scales generated ones.
 */
class DropTableWeightsTest {
    @Test
    fun `no table's main weights exceed one`() {
        val text = checkNotNull(javaClass.getResourceAsStream("/org/rsmod/api/death/drop_tables.tsv")) {
            "drop_tables.tsv not on the classpath"
        }.bufferedReader().readText()
        val sums = LinkedHashMap<String, Frac>()
        var current: String? = null
        for (raw in text.lines()) {
            val parts = raw.substringBefore('#').trimEnd().split('\t')
            when (parts[0]) {
                "table", "shared" -> current = raw.trim().also { sums[it] = Frac.ZERO }
                "main" -> current?.let { sums[it] = sums.getValue(it) + Frac(parts[5], parts[6]) }
                "sharedref" -> current?.let { sums[it] = sums.getValue(it) + Frac(parts[2], parts[3]) }
            }
        }
        check(sums.size > 100) { "parsed only ${sums.size} tables" }
        val over = sums.filterValues { it.overOne() }.map { (t, f) -> "$t = $f" }
        check(over.isEmpty()) { "main weights over 1: ${over.joinToString("; ")}" }
    }

    /**
     * Duke Sucellus (12191): the Wiki's one chain, exactly one result per kill. His main roll and every shared table
     * it reaches add up to exactly one, so no kill drops nothing from it; no tertiary rows; and each slot carries the
     * chain's rate (1/90 uniques, else 1/48 orb, else 1/25 tablet, else 1/200 ice quartz, else 1/5 supplies, else the
     * standard table) to the part per million.
     */
    @Test
    fun `duke sucellus's table is the wiki's one chain with no empty kill`() {
        val text = checkNotNull(javaClass.getResourceAsStream("/org/rsmod/api/death/drop_tables.tsv")) {
            "drop_tables.tsv not on the classpath"
        }.bufferedReader().readText()
        val blocks = LinkedHashMap<String, MutableList<List<String>>>()
        var current: String? = null
        for (raw in text.lines()) {
            val parts = raw.substringBefore('#').trimEnd().split('\t')
            when (parts[0]) {
                "table", "shared" -> current = "${parts[0]} ${parts[1]}".also { blocks[it] = ArrayList() }
                "main", "sharedref", "tertiary", "always", "alwaysref" -> current?.let { blocks.getValue(it) += parts }
            }
        }
        val duke = checkNotNull(blocks["table 12191"]) { "no table for 12191" }
        check(duke.none { it[0] != "main" && it[0] != "sharedref" }) { "rows outside the chain: $duke" }
        fun weight(row: List<String>) = if (row[0] == "sharedref") Frac(row[2], row[3]) else Frac(row[5], row[6])
        fun isOne(rows: List<List<String>>) = rows.map(::weight).fold(Frac.ZERO, Frac::plus).let { it.num == it.den }
        check(isOne(duke)) { "his main roll does not add up to one: $duke" }
        for (ref in duke.filter { it[0] == "sharedref" }.map { it[1] }) {
            val shared = checkNotNull(blocks["shared $ref"]) { "no shared table $ref" }
            check(shared.all { it[0] == "main" } && isOne(shared)) { "shared $ref does not add up to one: $shared" }
        }
        // Which drop sits in which slot (Wiki: unique, orb, tablet, quartz, supplies, then the standard table).
        val slots = listOf("dukeunique", "28334", "28333", "28270", "dukesupply", "dukestandard")
        check(duke.map { it[1].trim() } == slots) { "his slots hold ${duke.map { it[1] }}, the chain's $slots" }
        // His unique table's drops, each with its 24ths (Wiki): obj, amount, ppm.
        val uniques = blocks.getValue("shared dukeunique").map { Triple(it[1].trim(), it[2].trim(), it[5].trim()) }
        check(uniques == UNIQUES) { "his unique table is $uniques, the Wiki's $UNIQUES" }
        var rest = 1.0
        val chain = listOf(1.0 / 90, 1.0 / 48, 1.0 / 25, 1.0 / 200, 1.0 / 5, 1.0)
        val want = chain.map { p -> (rest * p).also { rest *= 1 - p } }
        val got = duke.map { weight(it).num.toDouble() / weight(it).den.toDouble() }
        check(got.size == want.size && got.zip(want).all { (g, w) -> kotlin.math.abs(g - w) <= 1.0 / PPM }) {
            "his slots ${got.map { it * PPM }}, the chain's ${want.map { it * PPM }}"
        }
    }

    private class Frac(val num: BigInteger, val den: BigInteger) {
        constructor(n: String, d: String) : this(n.trim().toBigInteger(), d.trim().toBigInteger())

        operator fun plus(o: Frac) = Frac(num * o.den + o.num * den, den * o.den)

        fun overOne() = num > den

        override fun toString() = "$num/$den"

        companion object {
            val ZERO = Frac(BigInteger.ZERO, BigInteger.ONE)
        }
    }

    private companion object {
        const val PPM = 1_000_000
        /** Virtus mask, top, legs 1/24 each; gold ring x1, x2 and magus vestige 3/24 each; chromium ingot 9/24; eye 3/24. */
        val UNIQUES =
            listOf(
                Triple("26241", "1", "41667"),
                Triple("26243", "1", "41667"),
                Triple("26245", "1", "41666"),
                Triple("1635", "1", "125000"),
                Triple("1635", "2", "125000"),
                Triple("28281", "1", "125000"),
                Triple("28276", "1", "375000"),
                Triple("28321", "1", "125000"),
            )
    }
}
