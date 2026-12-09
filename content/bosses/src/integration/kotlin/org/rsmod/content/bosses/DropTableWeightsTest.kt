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

    private class Frac(val num: BigInteger, val den: BigInteger) {
        constructor(n: String, d: String) : this(n.trim().toBigInteger(), d.trim().toBigInteger())

        operator fun plus(o: Frac) = Frac(num * o.den + o.num * den, den * o.den)

        fun overOne() = num > den

        override fun toString() = "$num/$den"

        companion object {
            val ZERO = Frac(BigInteger.ZERO, BigInteger.ONE)
        }
    }
}
