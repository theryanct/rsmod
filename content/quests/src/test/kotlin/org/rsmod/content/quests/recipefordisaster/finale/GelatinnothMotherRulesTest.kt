package org.rsmod.content.quests.recipefordisaster.finale

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.rsmod.game.hit.HitType

/** The Gelatinnoth Mother without a game world. Expected values are written out from the OSRS Wiki page named beside each. */
class GelatinnothMotherRulesTest {
    /** Wiki "Gelatinnoth Mother": "20x2 (ranged/magic)". */
    @Test
    fun `max hit`() = assertEquals(20, MotherRules.MAX_HIT, "Mother: max of each of her two hits")

    /** Wiki "Gelatinnoth Mother": "attack speed = 4". */
    @Test
    fun `attack speed`() = assertEquals(4, MotherRules.SPEED, "Mother: ticks between attacks")

    /** Wiki "Gelatinnoth Mother (Nightmare Zone)": "cycles through different colours every 18 seconds". */
    @Test
    fun `colour time`() = assertEquals(18_000, MotherRules.COLOUR_TICKS * 600, "Mother: milliseconds a colour lasts")

    /** Wiki "Gelatinnoth Mother": "after a certain amount of damage/hits". Authored: 60, a quarter of her 240. */
    @Test
    fun `damage changes the colour too`() =
        assertEquals(listOf(false, false, true, true), listOf(0, 59, 60, 61).map(MotherRules::changesEarly), "Mother: 0, 59, 60, 61 damage")

    /** Wiki "Gelatinnoth Mother": the table has "her colours in the order she cycles through them". */
    @Test
    fun `colour order`() {
        val seen = generateSequence(MotherColour.White) { it.next }.take(7).map { it.name }.toList()
        val wiki = listOf("White", "Blue", "Orange", "Brown", "Red", "Green", "White")
        assertEquals(wiki, seen, "Mother: colour order from white")
    }

    /** Wiki "Gelatinnoth Mother", "Weakness by colour". */
    @Test
    fun `each colour is hurt by its own attack only`() {
        val wiki =
            mapOf(
                "White" to "air spell",
                "Blue" to "water spell",
                "Orange" to "melee",
                "Brown" to "earth spell",
                "Red" to "fire spell",
                "Green" to "ranged",
            )
        val attacks =
            mapOf(
                "air spell" to (HitType.Magic to SpellElement.Air),
                "water spell" to (HitType.Magic to SpellElement.Water),
                "earth spell" to (HitType.Magic to SpellElement.Earth),
                "fire spell" to (HitType.Magic to SpellElement.Fire),
                "magic without an element" to (HitType.Magic to null),
                "melee" to (HitType.Melee to null),
                "ranged" to (HitType.Ranged to null),
                // Authored: the Wiki doesn't mention recoil or poison.
                "recoil or poison" to (HitType.Typeless to null),
            )
        val ours =
            MotherColour.entries.associate { colour ->
                colour.name to attacks.filterValues { (type, spell) -> colour.hurtBy(type, spell) }.keys.joinToString()
            }
        assertEquals(wiki, ours, "Mother: what hurts each colour")
    }

    /** Wiki "Gelatinnoth Mother": "She does not drop anything when killed". */
    @Test
    fun `drop`() = assertNull(MotherRules.drop, "Mother: drop")
}
