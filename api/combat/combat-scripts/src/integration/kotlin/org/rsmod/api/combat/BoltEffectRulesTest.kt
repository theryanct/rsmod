package org.rsmod.api.combat

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * rsmod-backlog#1453: the enchanted bolt effects' numbers against the Wiki pages "Ruby bolts (e)", "Diamond bolts (e)",
 * "Onyx bolts (e)", "Dragonstone bolts (e)", "Opal bolts (e)", "Jade bolts (e)", "Pearl bolts (e)", "Topaz bolts (e)",
 * "Sapphire bolts (e)", "Emerald bolts (e)" and "Dragonfire" (wiki-cache, 2026-12-28).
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
                BoltEffect.Opal to listOf(50, 50, 55, 55),
                BoltEffect.Pearl to listOf(60, 60, 66, 66),
                // "Can only be triggered while fighting other players"; 4% -> 4.4%.
                BoltEffect.Topaz to listOf(0, 40, 0, 44),
                // NPC mechanics 25% -> 27.5%, Player mechanics 5% -> 5.5%.
                BoltEffect.Sapphire to listOf(250, 50, 275, 55),
                // 55% (54% against players); the page's "61.5%" with the diary is 10% more: 60.5%.
                BoltEffect.Emerald to listOf(550, 540, 605, 594),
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
                "xbows_crossbow_bolts_bronze_tipped_opal_enchanted" to BoltEffect.Opal,
                "dragon_bolts_enchanted_opal" to BoltEffect.Opal,
                "br_dragon_bolts_enchanted_opal" to BoltEffect.Opal,
                "xbows_crossbow_bolts_iron_tipped_pearl_enchanted" to BoltEffect.Pearl,
                "dragon_bolts_enchanted_pearl" to BoltEffect.Pearl,
                "xbows_crossbow_bolts_steel_tipped_redtopaz_enchanted" to BoltEffect.Topaz,
                "dragon_bolts_enchanted_topaz" to BoltEffect.Topaz,
                "xbows_crossbow_bolts_mithril_tipped_sapphire_enchanted" to BoltEffect.Sapphire,
                "dragon_bolts_enchanted_sapphire" to BoltEffect.Sapphire,
                "xbows_crossbow_bolts_mithril_tipped_emerald_enchanted" to BoltEffect.Emerald,
                "dragon_bolts_enchanted_emerald" to BoltEffect.Emerald,
            )
        for ((bolt, effect) in want) assertEquals(effect, BoltEffectRules.effectOf(bolt), bolt)
        assertEquals(want.keys, BoltEffectRules.bolts)
        assertNull(BoltEffectRules.effectOf("xbows_crossbow_bolts_runite"))
        // Jade: "a passive effect in PvP combat" (Wiki "Stun (status)"); the knockdown waits for its Agility roll.
        assertNull(BoltEffectRules.effectOf("xbows_crossbow_bolts_blurite_tipped_jade_enchanted"))
        assertNull(BoltEffectRules.effectOf("dragon_bolts_enchanted_jade"))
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

    @Test
    fun `opal and pearl add a share of the ranged level, the pages' own examples`() {
        assertEquals(11, BoltEffectRules.opalBonus(112), "At 112 ranged level extra damage is 11")
        assertEquals(9, BoltEffectRules.opalBonus(99))
        assertEquals(4, BoltEffectRules.pearlBonus(60, fiery = true), "a Ranged level of 60 ... 4 extra damage against fiery")
        assertEquals(3, BoltEffectRules.pearlBonus(60, fiery = false), "... and 3 extra damage against non-fiery")
        assertEquals(6, BoltEffectRules.pearlBonus(99, fiery = true))
        assertEquals(4, BoltEffectRules.pearlBonus(99, fiery = false))
    }

    @Test
    fun `sapphire restores an eightieth of an npc's ranged level, and against players drains a twentieth for half`() {
        assertEquals(0, BoltEffectRules.sapphireNpcRestore(79))
        assertEquals(1, BoltEffectRules.sapphireNpcRestore(80), "1/80th of the enemy's Ranged level, rounded down")
        assertEquals(2, BoltEffectRules.sapphireNpcRestore(160))
        assertEquals(4, BoltEffectRules.sapphireDrain(99, targetHitpoints = 50), "level 99 in Ranged ... loses 4")
        assertEquals(2, BoltEffectRules.sapphireGain(4), "... and the attacker gains 2")
        assertEquals(5, BoltEffectRules.sapphireDrain(112, targetHitpoints = 50), "With boosts, up to 5 points")
        assertEquals(2, BoltEffectRules.sapphireGain(5), "though only 2 points will be restored")
        assertEquals(3, BoltEffectRules.sapphireDrain(99, targetHitpoints = 3), "no more than the Hitpoints left")
        assertEquals(0, BoltEffectRules.sapphireDrain(99, targetHitpoints = 0))
    }

    @Test
    fun `emerald poisons at 5, topaz drains 1 magic`() {
        assertEquals(5, BoltEffectRules.EMERALD_POISON)
        assertEquals(1, BoltEffectRules.TOPAZ_DRAIN)
    }
}
