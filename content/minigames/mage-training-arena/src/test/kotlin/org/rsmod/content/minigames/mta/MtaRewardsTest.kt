package org.rsmod.content.minigames.mta

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.content.minigames.mta.MtaReward
import org.rsmod.content.minigames.mta.MtaRewards

/** The same-package imports above keep tools/lint/import_scan.py (per directory) quiet. */
class MtaRewardsTest {
    private fun reward(obj: String): MtaReward = MtaRewards.stock.first { it.obj == obj }

    @Test
    fun `buying is refused without points`() {
        val none = IntArray(4)
        for (reward in MtaRewards.stock) {
            assertEquals(0, MtaRewards.affordable(none, reward, 1), reward.obj)
        }
    }

    @Test
    fun `one short in a single room refuses the purchase`() {
        val hat = reward("magictraining_infinityhat")
        // Telekinetic, Alchemist, Enchantment, Graveyard (Wiki: 350 / 400 / 3000 / 350).
        assertEquals(1, MtaRewards.affordable(intArrayOf(350, 400, 3000, 350), hat, 1))
        assertEquals(0, MtaRewards.affordable(intArrayOf(350, 399, 3000, 350), hat, 1))
    }

    @Test
    fun `free rooms do not limit rune purchases`() {
        // Law runes cost 2 Telekinetic and nothing else.
        assertEquals(5, MtaRewards.affordable(intArrayOf(10, 0, 0, 0), reward("lawrune"), 100))
    }

    @Test
    fun `stock matches the cache slot order and the shop totals`() {
        assertEquals(25, MtaRewards.stock.size)
        assertEquals("magictraining_wand_beg", MtaRewards.stock[0].obj)
        assertEquals("bh_rune_pouch", MtaRewards.stock[11].obj)
        assertEquals("bloodrune", MtaRewards.stock[24].obj)
        val infinity = MtaRewards.stock.filter { it.obj.startsWith("magictraining_infinity") }
        val totals = IntArray(4) { room -> infinity.sumOf { it.costs[room] } }
        assertEquals(listOf(1495, 1695, 14700, 1495), totals.toList())
    }

    @Test
    fun `wands upgrade from the previous tier`() {
        assertEquals("magictraining_wand_beg", reward("magictraining_wand_appr").upgradeFrom)
        assertEquals("magictraining_wand_appr", reward("magictraining_wand_teach").upgradeFrom)
        assertEquals("magictraining_wand_teach", reward("magictraining_wand_master").upgradeFrom)
    }

    @Test
    fun `hat tier follows the lowest total`() {
        assertEquals(0, MtaRewards.hatTier(intArrayOf(299, 1000, 1000, 1000)))
        assertEquals(1, MtaRewards.hatTier(intArrayOf(300, 300, 300, 300)))
        assertEquals(2, MtaRewards.hatTier(intArrayOf(600, 600, 600, 600)))
    }
}
