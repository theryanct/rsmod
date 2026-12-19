package org.rsmod.content.quests.recipefordisaster.finale

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.random.DefaultGameRandom
import org.rsmod.map.CoordGrid

/** Agrith-Na-Na without a game world. Expected values are written out from the OSRS Wiki page named beside each. */
class AgrithRulesTest {
    /** Wiki "Agrith-Na-Na (Nightmare Zone)": "16 (melee), 16 (magic)". RfdFinaleAgrithTest checks the melee in game. */
    @Test
    fun `max hit`() = assertEquals(16, AgrithRules.MAX_SPELL, "Agrith-Na-Na: spell max hit")

    /** Wiki "Agrith-Na-Na": "attack speed = 4". */
    @Test
    fun `attack speed`() = assertEquals(4, AgrithRules.SPEED, "Agrith-Na-Na: ticks between attacks")

    /** Wiki (Nightmare Zone): he "can teleport the player to himself when they are out of melee range". */
    @Test
    fun `some attacks from afar are the teleport`() {
        // Authored: the Wiki gives no odds; ours are 1 in 3.
        val pulls =
            (0 until 3).map { rolled ->
                AgrithRules.pulls { oneIn ->
                    assertEquals(3, oneIn, "Agrith-Na-Na: one teleport in this many attacks from afar")
                    rolled
                }
            }
        assertEquals(listOf(true, false, false), pulls, "Agrith-Na-Na: teleports, for each roll")
    }

    /** The game's own generator, fixed seed: 10,000 of 30,000 expected, give or take 4 standard deviations of 82. */
    @Test
    fun `a third of many attacks from afar are the teleport`() {
        val random = DefaultGameRandom(seed = 1)
        val pulls = (1..30_000).count { AgrithRules.pulls { oneIn -> random.of(oneIn) } }
        assertTrue(pulls in 9_672..10_328, "Agrith-Na-Na: $pulls teleports in 30000 attacks from afar")
    }

    /** Authored: the nearest tile he can hit in melee, so never a corner. */
    @Test
    fun `the teleport ends beside him`() {
        val boss = CoordGrid(1900, 5355, 2)
        val west = AgrithRules.beside(boss, size = 3, from = CoordGrid(1893, 5356, 2))
        assertEquals(12, west.toSet().size, "Agrith-Na-Na: tiles beside him")
        assertEquals(1899, west.first().x, "Agrith-Na-Na: lands west of him, coming from the west")
        val north = AgrithRules.beside(boss, size = 3, from = CoordGrid(1901, 5364, 2))
        assertEquals(5358, north.first().z, "Agrith-Na-Na: lands north of him, coming from the north")
        val corners = listOf(1899 to 5354, 1903 to 5354, 1899 to 5358, 1903 to 5358)
        assertTrue(west.none { (it.x to it.z) in corners }, "Agrith-Na-Na: lands on a corner")
        assertTrue(west.none { it.x in 1900..1902 && it.z in 5355..5357 }, "Agrith-Na-Na: lands under him")
    }

    /** Wiki "Agrith-Na-Na", Drops, 100%: Banana. */
    @Test
    fun `drop`() = assertEquals("banana", AgrithRules.drop.internalName, "Agrith-Na-Na: drop")
}
