package org.rsmod.content.other.special.attacks

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.special.attacks.melee.GodswordSpecialAttacks

/** The godsword specials (Wiki) and their LMS golden variants (manager 12-07, Ryan's LMS buys). */
class GodswordSpecialTest {
    @Test
    fun `the judgement and warstrike stack the hidden 1_1x before their own`() {
        // Wiki AGS: 1.1x rounded down, then 1.25x: a base 50 max hit gives 55, then 68.
        assertEquals(68, GodswordSpecialAttacks.godswordMaxHit(50, 1.25))
        assertEquals(60, GodswordSpecialAttacks.godswordMaxHit(50, 1.1))
        assertEquals(55, GodswordSpecialAttacks.godswordMaxHit(50, 1.0))
        assertEquals(0, GodswordSpecialAttacks.godswordMaxHit(0, 1.25))
    }

    @Test
    fun `healing blade restores half and a quarter, at least 10 and 5`() {
        assertEquals(10 to 5, GodswordSpecialAttacks.healingBladeRestore(0))
        assertEquals(10 to 5, GodswordSpecialAttacks.healingBladeRestore(19))
        assertEquals(30 to 15, GodswordSpecialAttacks.healingBladeRestore(60))
        assertEquals(31 to 16, GodswordSpecialAttacks.healingBladeRestore(61))
    }

    @Test
    fun GameTestState.`every godsword has a 50 percent special and its golden assets exist`() = runBasicGameTest {
        val energy = cacheTypes.enums.values.first { it.internalName == "sa_energy_requirements" }
        for (name in listOf("ags", "bgs", "sgs", "zgs", "agsg", "bgsg", "sgsg", "zgsg")) {
            val obj = cacheTypes.objs.values.first { it.internalName == name }
            assertEquals(500, energy.primitiveMap[obj.id], "sa_energy_requirements[$name]")
        }
        val seqs = cacheTypes.seqs.values.mapTo(HashSet()) { it.internalName }
        val spots = cacheTypes.spotanims.values.mapTo(HashSet()) { it.internalName }
        val varbits = cacheTypes.varbits.types.values.mapTo(HashSet()) { it.internalName }
        for (god in listOf("ags", "bgs", "sgs", "zgs")) {
            assertTrue("${god}_special_player" in seqs, "${god}_special_player")
            assertTrue("${god}_special_ornate_player" in seqs, "${god}_special_ornate_player")
            assertTrue("bh_unlocks_${god}_spec" in varbits, "bh_unlocks_${god}_spec")
        }
        for (god in listOf("armadyl", "bandos", "saradomin", "zamorak")) {
            assertTrue("dh_sword_update_${god}_special_spotanim" in spots, "$god spotanim")
            assertTrue("${god}_special_spotanim_gold" in spots, "$god gold spotanim")
        }
    }
}
