package org.rsmod.content.quests.recipefordisaster.finale

import org.rsmod.game.hit.HitType
import org.rsmod.game.type.obj.ObjType

/*
 * The numbers and plain rules of the finale's fights, with no game world. Each boss has its own unit
 * test (KaramelRulesTest, ..) that checks them against the Wiki. Each boss's script names the page of
 * every value, and which ones are authored.
 */

internal object KaramelRules {
    const val SPEED = 3
    const val SPELL_HITS = 2
    const val MAX_SPELL = 7
    const val MAX_BOLT = 20
    const val DRAIN = 3
    const val CLOSE_SPELL_ONE_IN = 3
    val drop: ObjType = FinaleDrops.choc_ice

    /** Her spell rather than her crossbow; [roll] gives a number from 0 until its argument. */
    inline fun casts(close: Boolean, roll: (Int) -> Int): Boolean = !close || roll(CLOSE_SPELL_ONE_IN) == 0

    /** What her spell leaves of a level. */
    fun drained(level: Int): Int = if (level > DRAIN) level - DRAIN else level
}

internal object DessourtRules {
    const val SPEED = 3
    const val BANANA_HIT = 5
    const val CLOSE_THROW_ONE_IN = 5
    val drop: ObjType = FinaleDrops.chocolate_dust

    /** One throw is a hit of each. */
    val bananaTypes = listOf(HitType.Magic, HitType.Ranged)

    /** His bananas rather than his melee attack; [roll] gives a number from 0 until its argument. */
    inline fun throws(close: Boolean, roll: (Int) -> Int): Boolean = !close || roll(CLOSE_THROW_ONE_IN) == 0
}

internal object MotherRules {
    const val SPEED = 4
    const val MAX_HIT = 20

    /** 18 seconds. */
    const val COLOUR_TICKS = 30
    val drop: ObjType? = null
}

internal enum class SpellElement {
    Air,
    Water,
    Earth,
    Fire,
}

/** The Gelatinnoth Mother's colours in the Wiki's order, and the only attack that hurts each. */
internal enum class MotherColour(private val type: HitType, private val element: SpellElement? = null) {
    White(HitType.Magic, SpellElement.Air),
    Blue(HitType.Magic, SpellElement.Water),
    Orange(HitType.Melee),
    Brown(HitType.Magic, SpellElement.Earth),
    Red(HitType.Magic, SpellElement.Fire),
    Green(HitType.Ranged);

    val next: MotherColour
        get() = entries[(ordinal + 1) % entries.size]

    /** [spell]: the element of the spell that hit her, or null for anything else. */
    fun hurtBy(hit: HitType, spell: SpellElement?): Boolean = hit == type && (element == null || spell == element)
}
