package org.rsmod.content.quests.recipefordisaster.finale

import org.rsmod.game.hit.HitType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid

/*
 * The numbers and plain rules of the finale's fights, with no game world. Each boss has its own unit
 * test (KaramelRulesTest, ..) that checks them against the Wiki. Each boss's script names the page of
 * every value, and which ones are authored. Flambeed, Karamel and the Culinaromancer have theirs in
 * content/bosses/specs: only what they drop is here.
 */

internal object FinaleLoot {
    val flambeed: ObjType = FinaleDrops.cake
    const val FLAMBEED_COUNT = 5
    val karamel: ObjType = FinaleDrops.choc_ice
    val culinaromancer: ObjType = FinaleDrops.cake
}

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
