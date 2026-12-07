package org.rsmod.content.bosses

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.barrows.BarrowsLoot
import org.rsmod.content.bosses.barrows.Brother

/** The Barrows chest against OSRS Wiki "Chest (Barrows)" (reward mechanics + main table). */
class BarrowsLootTest {
    @Test
    fun `reward potential, unique chance and bands match the Wiki`() {
        // All six brothers: combat sum 656 (+ monsters), +2 per brother; levels cap at 1000.
        check(BarrowsLoot.rewardPotential(656, 6) == 668)
        check(BarrowsLoot.rewardPotential(5000, 6) == 1012) { "max reward potential is 1012" }
        val wiki = listOf(392, 334, 276, 218, 160, 102)
        for (n in 1..6) check(BarrowsLoot.uniqueDenominator(n) == wiki[n - 1]) { "1/${wiki[n - 1]} for $n" }
        val bands = mapOf(1 to "coins", 380 to "coins", 381 to "mindrune", 506 to "chaosrune", 631 to "deathrune",
            756 to "bloodrune", 881 to "barrows_karil_ammo", 1006 to "keyhalf2", 1009 to "keyhalf1", 1012 to "dragon_med_helm")
        for ((v, obj) in bands) check(BarrowsLoot.band(v).obj == obj) { "RP $v -> ${BarrowsLoot.band(v).obj}, Wiki $obj" }
    }

    @Test
    fun `a chest never repeats a piece and only gives killed brothers' sets`() {
        val killed = listOf(Brother.Ahrim, Brother.Verac)
        // random 0 every time: every roll hits a unique (3 rolls for 2 brothers).
        val loot = BarrowsLoot.roll(killed, potential = 300) { 0 }.toMap()
        val pieces = loot.keys.filter { it.startsWith("barrows_") }
        check(pieces.size == 3 && pieces.toSet().size == 3) { "pieces: $pieces" }
        check(pieces.all { p -> killed.any { p.startsWith("barrows_${it.key}_") } }) { "unkilled brother's piece: $pieces" }
    }

    @Test
    fun `no brothers killed gives only main-table loot within the potential`() {
        // random bound-1 every time: never a unique (none available anyway), top of the band.
        val loot = BarrowsLoot.roll(emptyList(), potential = 400) { it - 1 }.toMap()
        check(loot.keys == setOf("mindrune")) { "RP 400 tops out in the mind rune band: $loot" }
        check(loot.getValue("mindrune") == 336)
    }

    @Test
    fun GameTestState.`every Barrows loot item exists in the cache`() = runGameTest {
        val objs = cacheTypes.objs.values.mapNotNull { it.internalName }.toSet()
        val names = BarrowsLoot.MAIN.map { it.obj } + Brother.entries.flatMap(BarrowsLoot::pieces) + BarrowsLoot.ELITE_CLUE
        val missing = names.filter { it !in objs }
        check(missing.isEmpty()) { "missing objs: $missing" }
    }
}
