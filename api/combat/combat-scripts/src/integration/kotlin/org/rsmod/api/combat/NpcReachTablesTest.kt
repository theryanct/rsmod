package org.rsmod.api.combat

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState

/**
 * Two tables give an npc its attack range: `npc_attacks.tsv` (its ranged or magic row: 7 or 10) and `npc_hybrid.tsv`
 * (a hybrid's own). An npc on both gets two edits of one field; if they differ the install never finds the cache packed
 * (Robert the Strong, 7 and 10: the server would not start). Every npc on both says the same, and the booted game gives
 * it that range.
 */
class NpcReachTablesTest {
    @Test
    fun GameTestState.`no npc gets two different reaches from npc_attacks and npc_hybrid`() = runGameTest {
        val hybrids =
            checkNotNull(NpcReachTablesTest::class.java.getResourceAsStream(HYBRID)) { "$HYBRID not found" }
                .bufferedReader()
                .use { it.readLines() }
                .filter { it.startsWith("hybrid\t") }
                .map { it.split('\t') }
                .associate { it[1] to it[2].trim().toInt() }
        val both = hybrids.filterKeys { NpcAttackStats.rangedMagic(it) != null }
        check(both.isNotEmpty()) { "no npc on both tables: the check would check nothing" }
        val clashes = both.filter { (npc, range) -> NpcAttackStats.rangedMagic(npc)!!.range != range }
        check(clashes.isEmpty()) {
            "npcs with two reaches: " + clashes.map { (npc, range) -> "$npc npc_hybrid $range, npc_attacks ${NpcAttackStats.rangedMagic(npc)!!.range}" }
        }
        for ((npc, range) in both) {
            val type = npcTypes.values.single { it.internalName == npc }
            check(type.attackRange == range) { "$npc: the game gives ${type.attackRange}, both tables $range" }
        }
    }

    private companion object {
        const val HYBRID = "/org/rsmod/api/combat/npc_hybrid.tsv"
    }
}
