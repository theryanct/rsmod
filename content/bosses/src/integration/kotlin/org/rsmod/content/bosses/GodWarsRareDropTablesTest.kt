package org.rsmod.content.bosses

import java.math.BigInteger
import org.junit.jupiter.api.Test

/**
 * The God Wars generals' rare drop tables (OSRS Wiki "God Wars Dungeon-variant rare drop table"), hand-added in
 * drop_tables.tsv until the drop tool reads `{{GWDRDT}}` (rsmod-backlog#1627): each of the three row by row as the page
 * has them, each adds up to one, and each general reaches the rare table at 8/127 and the gem table at 2/127 (Mod Ash,
 * cited on the page) with his whole roll adding up to one (his coins row is the page's less the coins these tables pay).
 */
class GodWarsRareDropTablesTest {
    @Test
    fun `the three tables are the wiki's, row by row`() {
        val blocks = blocks()
        for ((key, want) in TABLES) {
            val got = checkNotNull(blocks["shared $key"]) { "no shared $key" }
            check(got == want) { "shared $key is $got, pinned $want" }
            check(isOne(got)) { "shared $key does not add up to one: $got" }
        }
    }

    @Test
    fun `each general reaches them at 8 and 2 in 127, and his roll adds up to one`() {
        val blocks = blocks()
        for ((npc, coins) in GENERALS) {
            val rows = checkNotNull(blocks["table $npc"]) { "no table $npc" }
            check(listOf("sharedref", "gwdrdt", "8", "127") in rows) { "$npc: no 8/127 to the rare table: $rows" }
            check(listOf("sharedref", "gwdgem", "2", "127") in rows) { "$npc: no 2/127 to the gem table: $rows" }
            check(coins in rows) { "$npc: his coins row isn't $coins: $rows" }
            check(isOne(rows)) { "$npc: his roll does not add up to one: $rows" }
        }
    }

    private fun blocks(): Map<String, List<List<String>>> {
        val text =
            checkNotNull(javaClass.getResourceAsStream("/org/rsmod/api/death/drop_tables.tsv")) { "drop_tables.tsv not on the classpath" }
                .bufferedReader()
                .readText()
        val blocks = LinkedHashMap<String, MutableList<List<String>>>()
        var current: String? = null
        for (raw in text.lines()) {
            val parts = raw.substringBefore('#').trimEnd().split('\t').map(String::trim)
            when (parts[0]) {
                "table", "shared" -> current = "${parts[0]} ${parts[1]}".also { blocks[it] = ArrayList() }
                "main", "sharedref" -> current?.let { blocks.getValue(it) += parts }
            }
        }
        return blocks
    }

    /** The main and sharedref rows' numerators over their denominators add up to exactly one. */
    private fun isOne(rows: List<List<String>>): Boolean {
        var num = BigInteger.ZERO
        var den = BigInteger.ONE
        for (row in rows) {
            val (n, d) = if (row[0] == "sharedref") row[2] to row[3] else row[5] to row[6]
            val rd = d.toBigInteger()
            num = num * rd + n.toBigInteger() * den
            den *= rd
        }
        return num == den
    }

    private companion object {
        fun main(obj: Int, min: Int, max: Int, noted: Int, of128: Int) = listOf("main", "$obj", "$min", "$max", "$noted", "$of128", "128")

        fun ref(table: String, of128: Int) = listOf("sharedref", table, "$of128", "128")

        /** The page's three tables, in its order: obj, amount, noted, out of 128. */
        val TABLES =
            mapOf(
                "gwdrdt" to
                    listOf(
                        main(987, 1, 1, 0, 21), // Loop half of key
                        main(985, 1, 1, 0, 20), // Tooth half of key
                        main(995, 19500, 20000, 0, 20), // Coins
                        ref("gwdgem", 20),
                        main(561, 62, 67, 0, 3), // Nature rune
                        main(563, 40, 45, 0, 2), // Law rune
                        main(560, 40, 45, 0, 2), // Death rune
                        main(886, 145, 150, 0, 2), // Steel arrow
                        main(892, 38, 43, 0, 2), // Rune arrow
                        main(829, 15, 20, 0, 2), // Adamant javelin
                        main(1319, 1, 1, 0, 3), // Rune 2h sword
                        main(1373, 1, 1, 0, 3), // Rune battleaxe
                        main(1185, 1, 1, 0, 2), // Rune sq shield
                        main(1201, 1, 1, 0, 1), // Rune kiteshield
                        main(1149, 1, 1, 0, 1), // Dragon med helm
                        main(1289, 1, 1, 0, 5), // Rune shortsword
                        main(1615, 1, 1, 0, 2), // Dragonstone
                        main(442, 100, 100, 1, 2), // Silver ore, noted
                        ref("gwdmegarare", 15),
                    ),
                "gwdgem" to
                    listOf(
                        main(995, 19500, 20000, 0, 63), // Coins
                        main(1623, 1, 1, 0, 32), // Uncut sapphire
                        main(1621, 1, 1, 0, 16), // Uncut emerald
                        main(1619, 1, 1, 0, 8), // Uncut ruby
                        main(1452, 1, 1, 0, 3), // Chaos talisman
                        main(1617, 1, 1, 0, 2), // Uncut diamond
                        main(830, 5, 5, 0, 1), // Rune javelin
                        main(987, 1, 1, 0, 1), // Loop half of key
                        main(985, 1, 1, 0, 1), // Tooth half of key
                        ref("gwdmegarare", 1),
                    ),
                "gwdmegarare" to
                    listOf(
                        main(995, 19500, 20000, 0, 113), // Coins
                        main(1247, 1, 1, 0, 8), // Rune spear
                        main(2366, 1, 1, 0, 4), // Shield left half
                        main(1249, 1, 1, 0, 3), // Dragon spear
                    ),
            )

        /**
         * Each general's table and his 19500-20000 coins row: the page's (Graardor 31.7, K'ril 36.7, Zilyana 31.2, Kree'arra
         * 43.7, per 127) less the 3.7/127 these tables pay in coins ("including GDT and RDT", the page's note).
         */
        val GENERALS =
            mapOf(
                "2215" to listOf("main", "995", "19500", "20000", "0", "28", "127"),
                "3129" to listOf("main", "995", "19500", "20000", "0", "33", "127"),
                "2205" to listOf("main", "995", "19500", "20000", "0", "55", "254"),
                "3162" to listOf("main", "995", "19500", "20000", "0", "40", "127"),
            )
    }
}
