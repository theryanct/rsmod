package org.rsmod.content.quests.recipefordisaster.finale

import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.spec.SpecAttack
import org.rsmod.content.bosses.spec.SpecEffect
import org.rsmod.content.bosses.toolkit.BossAttackRules
import org.rsmod.game.type.obj.ObjType

/*
 * What the rules tests ask of the bosses that have a spec: read from content/bosses/specs, and chosen by the
 * boss template's own code. No number or rule may be written here.
 */

internal class SpecRules(key: String) {
    private val spec = BossSpecLoader.load(key)

    fun attack(name: String): SpecAttack = spec.attacks.single { it.name == name }

    fun effect(special: String, effect: String): SpecEffect =
        spec.specials.single { it.name == special }.effects.single { it.effect == effect }

    /** The one speed all attacks have. */
    val speed: Int = spec.attacks.map { it.speed }.distinct().single()

    fun uses(name: String, close: Boolean, roll: (Int) -> Int): Boolean =
        BossAttackRules.choose(spec.attacks, spec.byDistance, close, roll)?.name == name
}

internal fun SpecEffect.number(param: String): Int = (params.getValue(param) as Number).toInt()

internal object FlambeedRules {
    private val boss = SpecRules("flambeed")
    val SPEED = boss.speed
    val MAX_SPELL = boss.attack("fire_blast").maxHit
    const val DROP_COUNT = FinaleLoot.FLAMBEED_COUNT
    val drop: ObjType = FinaleLoot.flambeed

    fun casts(close: Boolean, roll: (Int) -> Int): Boolean = boss.uses("fire_blast", close, roll)
}

internal object KaramelRules {
    private val boss = SpecRules("karamel")
    private val hits = BossAttackRules.hits(boss.attack("semolina"), boss.effect("semolina", "hits").params)
    private val drain = boss.effect("semolina", "stat_drain")
    val SPEED = boss.speed
    val SPELL_HITS = hits.size
    val MAX_SPELL = hits.map { it.maxHit }.distinct().single()
    val MAX_BOLT = boss.attack("crossbow").maxHit
    val drop: ObjType = FinaleLoot.karamel

    fun casts(close: Boolean, roll: (Int) -> Int): Boolean = boss.uses("semolina", close, roll)

    fun drained(level: Int): Int =
        if (BossAttackRules.drains(level, drain.number("only_above"))) level - drain.number("amount") else level
}

internal object CulinaromancerRules {
    private val boss = SpecRules("culinaromancer")
    private val hits = boss.effect("fire_blast", "hits")
    val SPEED = boss.speed
    val MAX_SPELL = BossAttackRules.hits(boss.attack("fire_blast"), hits.params).single().maxHit
    val drop: ObjType = FinaleLoot.culinaromancer

    fun casts(close: Boolean, roll: (Int) -> Int): Boolean = boss.uses("fire_blast", close, roll)

    fun lands(roll: (Int) -> Int): Boolean = BossAttackRules.lands(hits.number("lands_one_in"), roll)
}
