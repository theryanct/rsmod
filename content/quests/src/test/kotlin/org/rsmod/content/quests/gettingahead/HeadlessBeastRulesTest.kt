package org.rsmod.content.quests.gettingahead

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossAttackRules

/**
 * The Headless Beast without a game world, read from his spec by the boss template's own code. Expected values are
 * written out from the OSRS Wiki page "Headless Beast", or marked as ours.
 */
class HeadlessBeastRulesTest {
    private val spec = BossSpecLoader.load("headless_beast")
    private val rock = spec.specials.single()

    /** Wiki: "max hit = 10 (Melee)", attack style slash, "attack speed = 4". */
    @Test
    fun `one melee attack, up to 10, every 4 ticks, and only next to the player`() {
        val attack = spec.attacks.single()
        assertEquals(Triple("melee_slash", 10, 4), Triple(attack.style, attack.maxHit, attack.speed))
        assertNull(BossAttackRules.choose(spec.attacks, spec.singleWithoutRoll, close = false) { 0 })
    }

    /** Wiki: "dealing 12-16 damage", avoided "by moving one tile away in any direction"; whatever the player's level. */
    @Test
    fun `a rock does 12 to 16 on one tile`() {
        for (level in listOf(10, 99)) assertEquals(12..16, BossAttackRules.damage(rock.params, level), "at $level Hitpoints")
        assertEquals(listOf(1, 0), listOf("count", "radius").map { (rock.params[it] as Number).toInt() }, "rocks, and tiles around each")
    }

    /** Ours: how often. The 5 ticks are the falling part of the rock's animation (the spec says how). */
    @Test
    fun `a rock after four or five attacks, 5 ticks in the air`() {
        assertEquals(mapOf("after_attacks" to listOf(4, 5)), rock.trigger)
        assertEquals(5, (rock.params["land_ticks"] as Number).toInt())
        assertEquals("ga_beast_rock_fall", rock.params["tile_spotanim"])
    }
}
