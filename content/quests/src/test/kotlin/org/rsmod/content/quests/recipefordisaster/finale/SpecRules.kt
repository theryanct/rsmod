package org.rsmod.content.quests.recipefordisaster.finale

import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.spec.SpecAttack
import org.rsmod.content.bosses.spec.SpecEffect
import org.rsmod.content.bosses.toolkit.BossAttackRules
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid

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
        BossAttackRules.choose(spec.attacks, spec.singleWithoutRoll, close, roll = roll)?.name == name

    /** The time every form has. */
    val formTicks: Int
        get() = checkNotNull(spec.npc.formTicks)

    fun changesEarly(damage: Int): Boolean = BossAttackRules.changesEarly(spec, damage)

    fun nextForm(npc: String): String = BossAttackRules.nextForm(spec, npc)

    fun hurts(npc: String, attack: HitType, spell: SpellElement?): Boolean =
        BossAttackRules.hurts(spec.forms.single { it.npc == npc }, attack, spell)
}

internal fun SpecEffect.number(param: String): Int = (params.getValue(param) as Number).toInt()

internal object AgrithRules {
    private val boss = SpecRules("agrith_na_na")
    val SPEED = boss.speed
    val MAX_SPELL = boss.attack("bananas").maxHit
    val drop: ObjType = FinaleLoot.agrith

    fun pulls(roll: (Int) -> Int): Boolean = boss.uses("teleport", close = false, roll)

    fun beside(boss: CoordGrid, size: Int, from: CoordGrid): List<CoordGrid> = AgrithNaNa.beside(boss, size, from)
}

internal object DessourtRules {
    private val boss = SpecRules("dessourt")
    private val hits = BossAttackRules.hits(boss.attack("bananas"), boss.effect("bananas", "hits").params)
    val SPEED = boss.speed
    val BANANA_HIT = hits.onEach { check(it.alwaysMax) { "$it is rolled" } }.map { it.maxHit }.distinct().single()
    val bananaTypes = hits.map { it.type }
    val drop: ObjType = FinaleLoot.dessourt

    fun throws(close: Boolean, roll: (Int) -> Int): Boolean = boss.uses("bananas", close, roll)
}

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

    fun drained(level: Int): Int = BossAttackRules.afterDrain(level, base = level, drain.params)
}

internal typealias SpellElement = org.rsmod.content.bosses.toolkit.SpellElement

private val mother = SpecRules("gelatinnoth_mother")

internal object MotherRules {
    private val hits = BossAttackRules.hits(mother.attack("volley"), mother.effect("volley", "hits").params)
    val SPEED = mother.speed
    val MAX_HIT = hits.map { it.maxHit }.distinct().single()
    val COLOUR_TICKS = mother.formTicks
    val drop: ObjType? = FinaleLoot.mother

    fun changesEarly(damage: Int): Boolean = mother.changesEarly(damage)
}

/** What the Wiki calls the colour each of her forms shows. */
internal enum class MotherColour(private val npc: String) {
    White("hundred_minion5_air"),
    Blue("hundred_minion5_water"),
    Orange("hundred_minion5_melee"),
    Brown("hundred_minion5_earth"),
    Red("hundred_minion5_fire"),
    Green("hundred_minion5_ranged");

    val next: MotherColour
        get() = entries.single { it.npc == mother.nextForm(npc) }

    fun hurtBy(hit: HitType, spell: SpellElement?): Boolean = mother.hurts(npc, hit, spell)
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
