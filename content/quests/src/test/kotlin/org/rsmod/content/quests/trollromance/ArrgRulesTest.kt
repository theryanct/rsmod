package org.rsmod.content.quests.trollromance

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.spec.SpecAttack
import org.rsmod.content.bosses.toolkit.BossAttackRules
import org.rsmod.game.hit.HitType

/**
 * Arrg without a game world, read from his spec by the boss template's own code. Expected values are written out from
 * the OSRS Wiki page named beside each, or marked as ours.
 */
class ArrgRulesTest {
    private val spec = BossSpecLoader.load("arrg")

    private fun params(attack: SpecAttack): Map<String, Any?>? =
        attack.special?.let { name -> spec.specials.single { it.name == name }.effects.single { it.effect == "hits" }.params }

    /** The attack next to the player for every number the roll can give, each once. */
    private val rolled: List<SpecAttack> by lazy {
        var sides = 0
        fun attack(number: Int) = checkNotNull(BossAttackRules.choose(spec.attacks, spec.singleWithoutRoll, close = true) { sides = it; number })
        attack(0)
        (0 until sides).map(::attack)
    }

    private fun share(which: (SpecAttack) -> Boolean): Double = rolled.count(which).toDouble() / rolled.size

    /** Wiki "Arrg": "max hit = 38 (melee), 30 (ranged)"; its attack style is slash. */
    @Test
    fun `melee up to 38, rocks up to 30`() {
        val max = spec.attacks.groupBy({ it.style }, { it.maxHit }).mapValues { it.value.toSet() }
        assertEquals(mapOf("melee_slash" to setOf(38), "ranged" to setOf(30)), max)
    }

    /** Wiki "Arrg": "attack speed = 4". */
    @Test
    fun `attack speed`() = assertEquals(setOf(4), spec.attacks.map { it.speed }.toSet(), "ticks between attacks")

    /** Wiki "Troll Romance": he "primarily" uses melee. The number is ours. */
    @Test
    fun `one attack in three is a rock`() = assertEquals(1.0 / 3, share { it.style == "ranged" }, 1e-9)

    /** Wiki "Troll Romance": "Both attacks can occasionally hit through protection prayers." The numbers are ours. */
    @Test
    fun `one attack in eight can go through prayer, of both kinds, and every second one of those misses`() {
        val through = { attack: SpecAttack -> attack.special != null }
        assertEquals(1.0 / 8, share(through), 1e-9)
        assertEquals(setOf("melee_slash", "ranged"), rolled.filter(through).map { it.style }.toSet())
        for (attack in spec.attacks.filter(through)) {
            val params = checkNotNull(params(attack))
            val hit = BossAttackRules.hits(attack, params).single()
            assertEquals(HitType.Typeless to attack.maxHit, hit.type to hit.maxHit, attack.name)
            assertEquals(2, (params["lands_one_in"] as Number).toInt(), "${attack.name}: lands one in")
        }
    }

    /** Wiki "Arrg": he "can be safespotted", which "negates the need to use prayers". */
    @Test
    fun `no attack at a player he isn't next to`() =
        assertNull(BossAttackRules.choose(spec.attacks, spec.singleWithoutRoll, close = false) { 0 })
}
