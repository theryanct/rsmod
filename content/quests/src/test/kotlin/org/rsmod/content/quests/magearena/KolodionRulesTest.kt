package org.rsmod.content.quests.magearena

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.spec.SpecAttack
import org.rsmod.content.bosses.toolkit.BossAttackRules
import org.rsmod.game.hit.HitType

/**
 * Kolodion's five forms without a game world, read from their specs by the boss template's own code. Expected values are
 * written out from the OSRS Wiki page named beside each, or marked as ours.
 */
class KolodionRulesTest {
    private val specs = listOf("human", "ogre", "spider", "ghost", "demon").associateWith { BossSpecLoader.load("kolodion_$it") }

    private fun params(spec: BossSpec, attack: SpecAttack): Map<String, Any?> =
        spec.specials.single { it.name == attack.special }.effects.single { it.effect == "hits" }.params

    /** Wiki "Kolodion": "attacks players with the three god spells, which all have a maximum hit of 20, regardless of his form". */
    @Test
    fun `every form has the three god spells, each a single magic hit of up to 20 that can miss`() {
        for ((form, spec) in specs) {
            val looks = setOf("saradomin_lightning", "gunthix_claw", "zamorak_flame")
            assertEquals(looks, spec.attacks.map { it.impactSpotanim }.toSet(), "$form: what is seen of them")
            assertEquals(3, spec.attacks.size, "$form: attacks")
            for (attack in spec.attacks) {
                val hit = BossAttackRules.hits(attack, params(spec, attack)).single()
                assertEquals(Triple(HitType.Magic, 20, true), Triple(hit.type, hit.maxHit, hit.accuracy), "$form: ${attack.name}")
            }
        }
    }

    /** Wiki "Kolodion": "attack speed" 7, and 4 for the demon. */
    @Test
    fun `attack speed`() {
        val expected = mapOf("human" to setOf(7), "ogre" to setOf(7), "spider" to setOf(7), "ghost" to setOf(7), "demon" to setOf(4))
        assertEquals(expected, specs.mapValues { (_, spec) -> spec.attacks.map { it.speed }.toSet() })
    }

    /** Ours: the Wiki doesn't say how often he casts each. */
    @Test
    fun `each spell is as likely as the others, near and far`() {
        for ((form, spec) in specs) {
            for (close in listOf(true, false)) {
                var sides = 0
                fun cast(number: Int) =
                    assertNotNull(BossAttackRules.choose(spec.attacks, spec.singleWithoutRoll, close) { sides = it; number }).let {
                        BossAttackRules.choose(spec.attacks, spec.singleWithoutRoll, close) { number }!!.name
                    }
                cast(0)
                val cast = (0 until sides).map(::cast).groupingBy { it }.eachCount()
                assertEquals(3, cast.size, "$form, close $close: $cast")
                assertEquals(1, cast.values.toSet().size, "$form, close $close: $cast")
            }
        }
    }

    /** Ours: they hurt 2 ticks after the cast, and do nothing else to the player. Wiki "Kolodion": poisonous, so each counts as an attack. */
    @Test
    fun `a spell hurts after two ticks, does nothing else, and can poison`() {
        for ((form, spec) in specs) {
            assertEquals(listOf("hits"), spec.specials.flatMap { special -> special.effects.map { it.effect } }, "$form: effects")
            for (attack in spec.attacks) {
                val params = params(spec, attack)
                assertEquals(2, BossAttackRules.hits(attack, params).single().delay, "$form: ${attack.name}")
                assertEquals(true, params["as_attack"], "$form: ${attack.name}")
            }
        }
    }
}
