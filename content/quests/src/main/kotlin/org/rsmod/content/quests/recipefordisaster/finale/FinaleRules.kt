package org.rsmod.content.quests.recipefordisaster.finale

import org.rsmod.game.hit.HitType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid

/*
 * The numbers and plain rules of the finale's fights, with no game world. Each boss has its own unit
 * test (KaramelRulesTest, ..) that checks them against the Wiki. Each boss's script names the page of
 * every value, and which ones are authored.
 */

internal object AgrithRules {
    const val SPEED = 4
    const val MAX_SPELL = 16
    const val PULL_ONE_IN = 3
    val drop: ObjType = FinaleDrops.banana

    /** From afar: he teleports the player to him instead of casting; [roll] gives a number from 0 until its argument. */
    inline fun pulls(roll: (Int) -> Int): Boolean = roll(PULL_ONE_IN) == 0

    /** The tiles in melee reach of a [size] wide boss at [boss] (its south-west tile), nearest to [from] first. */
    fun beside(boss: CoordGrid, size: Int, from: CoordGrid): List<CoordGrid> =
        (0 until size)
            .flatMap { listOf(boss.translate(-1, it), boss.translate(size, it), boss.translate(it, -1), boss.translate(it, size)) }
            .sortedBy { it.chebyshevDistance(from) }
}

internal object FlambeedRules {
    const val SPEED = 4
    const val MAX_SPELL = 25
    const val SPELL_ONE_IN = 3
    const val DROP_COUNT = 5
    val drop: ObjType = FinaleDrops.cake

    /** His spell rather than his melee attack, up close only; [roll] gives a number from 0 until its argument. */
    inline fun casts(close: Boolean, roll: (Int) -> Int): Boolean = close && roll(SPELL_ONE_IN) == 0
}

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

    /** A quarter of her 240 hitpoints. */
    const val COLOUR_DAMAGE = 60
    val drop: ObjType? = null

    /** She changes colour early once [damage] has been dealt in the one she has. */
    fun changesEarly(damage: Int): Boolean = damage >= COLOUR_DAMAGE
}

internal object CulinaromancerRules {
    const val SPEED = 4
    const val MAX_SPELL = 25
    const val LAND_ONE_IN = 3
    const val SPELL_ONE_IN = 2
    val drop: ObjType = FinaleDrops.cake

    /** His spell rather than his melee attack, up close only; [roll] gives a number from 0 until its argument. */
    inline fun casts(close: Boolean, roll: (Int) -> Int): Boolean = close && roll(SPELL_ONE_IN) == 0

    /** His spell hits, whatever the player wears; [roll] gives a number from 0 until its argument. */
    inline fun lands(roll: (Int) -> Int): Boolean = roll(LAND_ONE_IN) == 0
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
