package org.rsmod.content.quests.horrorfromthedeep

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.spec.SpecAttack
import org.rsmod.content.bosses.toolkit.BossAttackRules
import org.rsmod.content.bosses.toolkit.SpellElement
import org.rsmod.game.hit.HitType

/**
 * The Dagannoth Mother without a game world, read from her spec by the boss template's own code. Expected values are
 * written out from the OSRS Wiki page named beside each.
 */
class DagannothMotherRulesTest {
    private val spec = BossSpecLoader.load("dagannoth_mother")

    /** What the game would use in [form], next to the player or not. */
    private fun attack(form: String, close: Boolean): SpecAttack? =
        BossAttackRules.choose(
            spec.attacks.filter { it.whenForm == null || it.whenForm == form },
            spec.singleWithoutRoll,
            close,
        ) { error("she has one attack at a time, so nothing to roll for") }

    private fun colour(form: String): String = MotherColours.byNpc.getValue(form).name

    /** Wiki "Dagannoth mother": "9 (Melee), 12x2 (Ranged)"; "Horror from the Deep": ranged from afar, melee up close. */
    @Test
    fun `melee up to 9 up close, two ranged hits up to 12 from afar, in every colour`() {
        for (form in spec.forms.map { it.npc }) {
            val near = checkNotNull(attack(form, close = true))
            assertEquals("melee_crush 9", "${near.style} ${near.maxHit}", "${colour(form)}, up close")
            val far = checkNotNull(attack(form, close = false))
            val params = spec.specials.single { it.name == far.special }.effects.single { it.effect == "hits" }.params
            val hits = BossAttackRules.hits(far, params).map { "${it.type} ${it.maxHit} can miss ${it.accuracy}" }
            assertEquals(List(2) { "Ranged 12 can miss true" }, hits, "${colour(form)}, from afar")
        }
    }

    /** Wiki "Dagannoth mother": "attack speed = 4". */
    @Test
    fun `attack speed`() = assertEquals(setOf(4), spec.attacks.map { it.speed }.toSet(), "ticks between attacks")

    /** Wiki "Dagannoth mother": "cycles through different colours every 18 seconds"; damage doesn't change them. */
    @Test
    fun `colour time`() {
        assertEquals(18_000, checkNotNull(spec.npc.formTicks) * 600, "milliseconds a colour lasts")
        assertEquals(false, BossAttackRules.changesEarly(spec, 120), "changes early after 120 damage")
    }

    /** Wiki "Transcript:Horror from the Deep": blue, orange, brown, red, green, white; she comes out white. */
    @Test
    fun `colour order`() {
        val seen = generateSequence(spec.npc.main) { BossAttackRules.nextForm(spec, it) }.take(7).map(::colour).toList()
        assertEquals(listOf("white", "blue", "orange", "brown", "red", "green", "white"), seen)
    }

    /** Wiki "Dagannoth mother", "Weakness by colour". */
    @Test
    fun `each colour is hurt by its own attack only`() {
        val wiki =
            mapOf(
                "white" to "air spell",
                "blue" to "water spell",
                "orange" to "melee",
                "brown" to "earth spell",
                "red" to "fire spell",
                "green" to "ranged",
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
                // Our choice: the Wiki doesn't mention poison, thralls or Vengeance (rsmod-backlog#1340).
                "damage of no type" to (HitType.Typeless to null),
            )
        val ours =
            spec.forms.associate { form ->
                colour(form.npc) to
                    attacks.filterValues { (type, spell) -> BossAttackRules.hurts(form, type, spell) }.keys.joinToString()
            }
        assertEquals(wiki, ours, "what hurts each colour")
    }

    /** Named after the colours in the cache, which is all we have to go by. */
    @Test
    fun `each colour has its own spines`() {
        val ours = spec.forms.associate { it.npc.removePrefix("horror_dagganoth_") to attack(it.npc, close = false)?.projectile }
        assertEquals(ours.keys.associateWith { "horror_spines_travel_$it" }, ours)
        assertEquals(6, ours.size)
    }
}
