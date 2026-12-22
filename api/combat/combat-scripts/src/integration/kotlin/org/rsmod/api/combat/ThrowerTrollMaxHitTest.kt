package org.rsmod.api.combat

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

/**
 * rsmod-backlog#1389: the two kinds of thrower troll keep their own infobox's max hit (`npc_attacks.tsv`).
 * - Trollheim (troll_thrower1-5, ids 4135-4139): OSRS Wiki "Thrower troll (Trollheim)" (oldid 15200204): level 68,
 *   max hit 10, Ranged, speed 7.
 * - Death Plateau (death_troll_thrower1-5): OSRS Wiki "Thrower Troll": max hit 6.
 * The Wiki's "Neitiznot shield" says the shield takes thrower trolls' rocks "from 6 to 2" (Mod Ash, 29 October 2020: "0-6
 * to 0-2"); it doesn't name the Trollheim ones, whose own page gives 10 (manager 12-20: the specific page wins). The
 * shield's cap is #1384's.
 */
class ThrowerTrollMaxHitTest {
    @Test
    fun `trollheim throwers hit up to 10, death plateau throwers up to 6, both ranged at speed 7`() {
        for ((npcs, max) in listOf(TROLLHEIM to 10, DEATH_PLATEAU to 6)) {
            for (npc in npcs) {
                val attack = checkNotNull(NpcAttackStats.rangedMagic(npc)) { "$npc has no ranged attack row" }
                assertFalse(attack.magic, "$npc throws rocks (ranged)")
                assertEquals(max, attack.maxHit, "$npc max hit")
                assertEquals(7, attack.speed, "$npc attack speed")
            }
        }
    }

    private companion object {
        val TROLLHEIM = (1..5).map { "troll_thrower$it" }
        val DEATH_PLATEAU = (1..5).map { "death_troll_thrower$it" }
    }
}
