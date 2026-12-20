package org.rsmod.content.quests.idesofmilk

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossAttackRules

/**
 * The bull of The Ides of Milk without a game world, read from his spec by the boss template's own code. Expected values
 * are written out from the OSRS Wiki page named beside each, or marked as ours.
 */
class BullRulesTest {
    private val spec = BossSpecLoader.load("bull")
    private val charge = spec.specials.single { it.name == "charge" }
    private val slam = spec.specials.single { it.name == "slam" }

    /** Wiki "Brutus": "max hit = 3 (melee)", attack style crush, "attack speed = 5". */
    @Test
    fun `one melee attack, up to 3, every 5 ticks, and only next to the player`() {
        val attack = spec.attacks.single()
        assertEquals(Triple("melee_crush", 3, 5), Triple(attack.style, attack.maxHit, attack.speed))
        assertNull(BossAttackRules.choose(spec.attacks, spec.singleWithoutRoll, close = false) { 0 })
    }

    /** Wiki "The Ides of Milk": "After three melee attacks, he will also start using his special attacks after 1-6 hits". */
    @Test
    fun `the first special after three attacks, the others after one to six, in turn`() {
        val trigger = mapOf("after_attacks" to listOf(1, 6), "first_after" to 3, "cycle" to "alternate")
        assertEquals(listOf(trigger, trigger), listOf(charge.trigger, slam.trigger))
    }

    /** Wiki "Brutus": he growls before the charge and snorts before he stomps, "between 1 and 3 times". The ticks are brutus.toml's. */
    @Test
    fun `both are announced`() {
        assertEquals("*growls*" to 3, charge.telegraphText to charge.telegraphTicks)
        assertEquals("*snorts*" to 4, slam.telegraphText to slam.telegraphTicks)
        assertEquals(listOf(1, 3), slam.params["repeats"])
    }

    /** Wiki "The Ides of Milk": "around 30-40% of their health" at a low level, "a max hit of upwards of 19". Ours: that rule at every level. */
    @Test
    fun `a special takes 30 to 40 percent of the Hitpoints level, never more than 19, and one never kills an unhurt player`() {
        for (special in listOf(charge, slam)) {
            for (level in 10..99) {
                val damage = checkNotNull(BossAttackRules.damage(special.params, level))
                assertEquals(minOf(19, level * 40 / 100), damage.last, "${special.name} at $level: the most")
                assertEquals(minOf(15, level * 30 / 100), damage.first, "${special.name} at $level: the least")
                assertTrue(damage.last < level, "${special.name} at $level")
            }
        }
    }
}
