package org.rsmod.api.combat

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * rsmod-backlog#1453: the enchanted bolt effects' numbers against the Wiki pages "Ruby bolts (e)", "Diamond bolts (e)",
 * "Onyx bolts (e)", "Dragonstone bolts (e)" and "Dragonfire" (wiki-cache, 2026-12-28).
 */
class BoltEffectRulesTest {
    @Test
    fun `chances per thousand, with and without the Kandarin Hard diary`() {
        // effect to (PvM, PvP, PvM with the diary, PvP with the diary): the pages' percentages.
        val wiki =
            mapOf(
                BoltEffect.Ruby to listOf(60, 110, 66, 121),
                BoltEffect.Diamond to listOf(100, 50, 110, 55),
                BoltEffect.Onyx to listOf(110, 100, 121, 110),
                BoltEffect.Dragonstone to listOf(60, 60, 66, 66),
            )
        assertEquals(BoltEffect.entries.toSet(), wiki.keys)
        for ((effect, want) in wiki) {
            val got =
                listOf(false to false, true to false, false to true, true to true).map { (pvp, diary) ->
                    BoltEffectRules.chance(effect, pvp, diary)
                }
            assertEquals(want, got, "$effect")
        }
    }

    @Test
    fun `ruby hits 20 percent of the target's hitpoints up to 100 and costs 10 percent of the player's, rounded down`() {
        assertEquals(40, BoltEffectRules.rubyDamage(200))
        assertEquals(19, BoltEffectRules.rubyDamage(99))
        assertEquals(100, BoltEffectRules.rubyDamage(500))
        assertEquals(100, BoltEffectRules.rubyDamage(3000))
        // Corporeal Beast/Strategies: his cut "before the cap of 100 damage".
        assertEquals(50, BoltEffectRules.rubyDamage(500) { it / 2 })
        assertEquals(100, BoltEffectRules.rubyDamage(1000) { it / 2 })
        assertEquals(9, BoltEffectRules.rubyCost(99))
        assertEquals(1, BoltEffectRules.rubyCost(10))
        assertEquals(0, BoltEffectRules.rubyCost(9), "below 10 hitpoints nothing can be spared")
    }

    @Test
    fun `onyx heals a quarter of the damage, dragonstone adds a fifth of the visible ranged level`() {
        assertEquals(10, BoltEffectRules.onyxHeal(43))
        assertEquals(0, BoltEffectRules.onyxHeal(3))
        assertEquals(22, BoltEffectRules.dragonstoneBonus(112), "the page's own example")
        assertEquals(19, BoltEffectRules.dragonstoneBonus(99))
        assertEquals(1.15, BoltEffectRules.DIAMOND_MAX_HIT)
        assertEquals(1.2, BoltEffectRules.ONYX_MAX_HIT)
    }

    @Test
    fun `each enchanted bolt has its effect, and plain bolts none`() {
        val want =
            mapOf(
                "xbows_crossbow_bolts_adamantite_tipped_ruby_enchanted" to BoltEffect.Ruby,
                "dragon_bolts_enchanted_ruby" to BoltEffect.Ruby,
                "xbows_crossbow_bolts_adamantite_tipped_diamond_enchanted" to BoltEffect.Diamond,
                "dragon_bolts_enchanted_diamond" to BoltEffect.Diamond,
                "br_dstone_bolts_e" to BoltEffect.Diamond,
                "xbows_crossbow_bolts_runite_tipped_onyx_enchanted" to BoltEffect.Onyx,
                "dragon_bolts_enchanted_onyx" to BoltEffect.Onyx,
                "xbows_crossbow_bolts_runite_tipped_dragonstone_enchanted" to BoltEffect.Dragonstone,
                "dragon_bolts_enchanted_dragonstone" to BoltEffect.Dragonstone,
            )
        for ((bolt, effect) in want) assertEquals(effect, BoltEffectRules.effectOf(bolt), bolt)
        assertEquals(want.keys, BoltEffectRules.bolts)
        assertNull(BoltEffectRules.effectOf("xbows_crossbow_bolts_runite"))
        assertNull(BoltEffectRules.effectOf(null))
    }

    @Test
    fun `only monsters both fiery and draconic are immune to dragonfire, and onyx knows the undead`() {
        assertTrue(BoltEffectRules.dragonfireImmune("black_dragon", draconicParam = false), "black dragon: dragon, fiery")
        assertFalse(BoltEffectRules.dragonfireImmune("ancient_wyvern", draconicParam = false), "draconic, not fiery")
        assertFalse(BoltEffectRules.dragonfireImmune("firegiant", draconicParam = false), "fiery, not draconic")
        assertTrue(BoltEffectRules.dragonfireImmune("firegiant", draconicParam = true), "the cache's draconic param counts")
        assertFalse(BoltEffectRules.dragonfireImmune(null, draconicParam = true))
        assertTrue(BoltEffectRules.undead("ahoy_undead_cow", undeadParam = false))
        assertTrue(BoltEffectRules.undead("cow", undeadParam = true))
        assertFalse(BoltEffectRules.undead("cow", undeadParam = false))
    }
}
