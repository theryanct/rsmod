package org.rsmod.content.quests.recipefordisaster.finale

import org.rsmod.game.hit.HitType
import org.rsmod.game.type.obj.ObjType

/*
 * The numbers and plain rules of the finale's fights, with no game world. Each boss has its own unit
 * test (KaramelRulesTest, ..) that checks them against the Wiki. Each boss's script names the page of
 * every value, and which ones are authored. Every boss but the Gelatinnoth Mother has its own in
 * content/bosses/specs: only what they drop is here.
 */

internal object FinaleLoot {
    val agrith: ObjType = FinaleDrops.banana
    val flambeed: ObjType = FinaleDrops.cake
    const val FLAMBEED_COUNT = 5
    val karamel: ObjType = FinaleDrops.choc_ice
    val dessourt: ObjType = FinaleDrops.chocolate_dust
    val culinaromancer: ObjType = FinaleDrops.cake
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
