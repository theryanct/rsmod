package org.rsmod.content.other.special.weapons.magic

import org.rsmod.content.other.special.weapons.configs.PoweredStaffObjs as objs
import org.rsmod.content.other.special.weapons.configs.PoweredStaffSeqs as seqs
import org.rsmod.content.other.special.weapons.configs.PoweredStaffSpots as spots
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.seq.SeqType
import org.rsmod.game.type.spot.SpotanimType

/** What a powered staff's built-in spell adds to a landed hit. */
public enum class StaffEffect {
    None,
    /** Sanguinesti (Wiki): 1/5 of successful hits deal 8 more and heal half the damage dealt. */
    LifeLeech,
    /**
     * Thammaron's / accursed sceptre (Wiki): +50% magic accuracy and damage against any npc in the
     * Wilderness; only charges beyond the 1,000-ether activation deposit power the spell.
     */
    Wilderness,
}

/**
 * One powered staff family (Wiki numbers; pages in ~/code/wiki-cache). [variants]: charged ->
 * uncharged objs sharing the spell. [full]: "(full)" forms that turn into [variants]' first
 * charged obj holding [fullCharges]. [materials] per charge; [refunded] come back on Uncharge.
 *
 * Projectiles use the standard `magic_spell` projanim (approximate: no source for the staves'
 * own). Thammaron's/accursed have no sourced cast or impact spotanim: none is played.
 */
public class PoweredStaffSpec(
    public val name: String,
    public val variants: List<Pair<ObjType, ObjType>>,
    public val maxCharges: Int,
    public val materials: List<Pair<ObjType, Int>>,
    public val refunded: List<ObjType>,
    public val maxHit: (Int) -> Int,
    public val castSeq: SeqType,
    public val castSpot: SpotanimType?,
    public val travelSpot: SpotanimType,
    public val impactSpot: SpotanimType?,
    public val effect: StaffEffect = StaffEffect.None,
    public val healSpot: SpotanimType? = null,
    public val deposit: Int = 0,
    public val full: List<ObjType> = emptyList(),
    public val fullCharges: Int = 0,
) {
    public val charged: List<ObjType> get() = variants.map { it.first }
    public val uncharged: List<ObjType> get() = variants.map { it.second }
}

public object PoweredStaffMaxHits {
    /** Wiki: floor(Magic / 3) - 5; always at least 1. */
    public fun seas(magic: Int): Int = (magic / 3 - 5).coerceAtLeast(1)

    /** Wiki: floor(Magic / 3) - 2. */
    public fun swamp(magic: Int): Int = (magic / 3 - 2).coerceAtLeast(1)

    /** Wiki (Sanguinesti staff page): floor(Magic / 3): 27 at 82, 41 at 123. */
    public fun sanguinesti(magic: Int): Int = (magic / 3).coerceAtLeast(1)

    /** Wiki: floor(Magic / 3) - 8. */
    public fun thammaron(magic: Int): Int = (magic / 3 - 8).coerceAtLeast(1)

    /** Wiki: Magic / 3 - 6 (17 at 70, 18 at 72). */
    public fun accursed(magic: Int): Int = (magic / 3 - 6).coerceAtLeast(1)

    /** Wiki: floor((8 * Magic + 96) / 37). */
    public fun warped(magic: Int): Int = ((8 * magic + 96) / 37).coerceAtLeast(1)
}

public object PoweredStaffSpecs {
    private val tridentRunes = listOf(objs.death_rune to 1, objs.chaos_rune to 1, objs.fire_rune to 5)

    public val seas: PoweredStaffSpec =
        PoweredStaffSpec(
            name = "trident of the seas",
            variants = listOf(objs.tots_charged to objs.tots_uncharged, objs.tots_charged_orn to objs.tots_uncharged_orn),
            maxCharges = 2_500,
            // Wiki: uncharging returns only the runes; the coins are lost.
            materials = tridentRunes + (objs.coins to 10),
            refunded = listOf(objs.death_rune, objs.chaos_rune, objs.fire_rune),
            maxHit = PoweredStaffMaxHits::seas,
            castSeq = seqs.cast,
            castSpot = spots.seas_cast,
            travelSpot = spots.seas_travel,
            impactSpot = spots.seas_impact,
            full = listOf(objs.tots, objs.tots_orn),
            fullCharges = 2_500,
        )

    public val seasE: PoweredStaffSpec =
        PoweredStaffSpec(
            name = "trident of the seas (e)",
            variants = listOf(objs.tots_i_charged to objs.tots_i_uncharged, objs.tots_i_charged_orn to objs.tots_i_uncharged_orn),
            maxCharges = 20_000,
            materials = tridentRunes + (objs.coins to 10),
            refunded = listOf(objs.death_rune, objs.chaos_rune, objs.fire_rune),
            maxHit = PoweredStaffMaxHits::seas,
            castSeq = seqs.cast,
            castSpot = spots.seas_cast,
            travelSpot = spots.seas_travel,
            impactSpot = spots.seas_impact,
        )

    public val swamp: PoweredStaffSpec =
        PoweredStaffSpec(
            name = "trident of the swamp",
            variants =
                listOf(objs.toxic_tots_charged to objs.toxic_tots_uncharged, objs.toxic_tots_charged_orn to objs.toxic_tots_uncharged_orn),
            maxCharges = 2_500,
            // Wiki: the scales come back too (they drop with the trident on death).
            materials = tridentRunes + (objs.zulrah_scales to 1),
            refunded = listOf(objs.death_rune, objs.chaos_rune, objs.fire_rune, objs.zulrah_scales),
            maxHit = PoweredStaffMaxHits::swamp,
            castSeq = seqs.cast,
            castSpot = spots.swamp_cast,
            travelSpot = spots.swamp_travel,
            impactSpot = spots.swamp_impact,
        )

    public val swampE: PoweredStaffSpec =
        PoweredStaffSpec(
            name = "trident of the swamp (e)",
            variants =
                listOf(
                    objs.toxic_tots_i_charged to objs.toxic_tots_i_uncharged,
                    objs.toxic_tots_i_charged_orn to objs.toxic_tots_i_uncharged_orn,
                ),
            maxCharges = 20_000,
            materials = tridentRunes + (objs.zulrah_scales to 1),
            refunded = listOf(objs.death_rune, objs.chaos_rune, objs.fire_rune, objs.zulrah_scales),
            maxHit = PoweredStaffMaxHits::swamp,
            castSeq = seqs.cast,
            castSpot = spots.swamp_cast,
            travelSpot = spots.swamp_travel,
            impactSpot = spots.swamp_impact,
        )

    public val sanguinesti: PoweredStaffSpec =
        PoweredStaffSpec(
            name = "sanguinesti staff",
            variants = listOf(objs.sang to objs.sang_uncharged),
            maxCharges = 20_000,
            materials = listOf(objs.blood_rune to 2),
            refunded = listOf(objs.blood_rune),
            maxHit = PoweredStaffMaxHits::sanguinesti,
            castSeq = seqs.cast,
            castSpot = spots.sang_cast,
            travelSpot = spots.sang_travel,
            impactSpot = spots.sang_impact,
            effect = StaffEffect.LifeLeech,
            healSpot = spots.sang_heal,
        )

    public val holySanguinesti: PoweredStaffSpec =
        PoweredStaffSpec(
            name = "holy sanguinesti staff",
            variants = listOf(objs.sang_or to objs.sang_uncharged_or),
            maxCharges = 20_000,
            materials = listOf(objs.blood_rune to 2),
            refunded = listOf(objs.blood_rune),
            maxHit = PoweredStaffMaxHits::sanguinesti,
            castSeq = seqs.cast,
            castSpot = spots.sang_or_cast,
            travelSpot = spots.sang_or_travel,
            impactSpot = spots.sang_or_impact,
            effect = StaffEffect.LifeLeech,
            healSpot = spots.sang_or_heal,
        )

    public val thammaron: PoweredStaffSpec =
        PoweredStaffSpec(
            name = "Thammaron's sceptre",
            variants = listOf(objs.thammaron to objs.thammaron_uncharged, objs.thammaron_a to objs.thammaron_a_uncharged),
            // Wiki: up to 17,000 ether, the first 1,000 an activation deposit; all of it comes back.
            maxCharges = 17_000,
            materials = listOf(objs.revenant_ether to 1),
            refunded = listOf(objs.revenant_ether),
            maxHit = PoweredStaffMaxHits::thammaron,
            castSeq = seqs.cast,
            castSpot = null,
            travelSpot = spots.thammaron_travel,
            impactSpot = null,
            effect = StaffEffect.Wilderness,
            deposit = 1_000,
        )

    public val accursed: PoweredStaffSpec =
        PoweredStaffSpec(
            name = "accursed sceptre",
            variants = listOf(objs.accursed to objs.accursed_uncharged, objs.accursed_a to objs.accursed_a_uncharged),
            maxCharges = 17_000,
            materials = listOf(objs.revenant_ether to 1),
            refunded = listOf(objs.revenant_ether),
            maxHit = PoweredStaffMaxHits::accursed,
            castSeq = seqs.cast,
            castSpot = null,
            travelSpot = spots.thammaron_travel,
            impactSpot = null,
            effect = StaffEffect.Wilderness,
            deposit = 1_000,
        )

    public val warped: PoweredStaffSpec =
        PoweredStaffSpec(
            name = "warped sceptre",
            variants = listOf(objs.warped to objs.warped_uncharged),
            maxCharges = 20_000,
            // Wiki: uncharging grants all the runes back.
            materials = listOf(objs.chaos_rune to 2, objs.earth_rune to 5),
            refunded = listOf(objs.chaos_rune, objs.earth_rune),
            maxHit = PoweredStaffMaxHits::warped,
            castSeq = seqs.warped_cast,
            castSpot = spots.warped_cast,
            travelSpot = spots.warped_travel,
            impactSpot = spots.warped_impact,
        )

    public val all: List<PoweredStaffSpec> =
        listOf(seas, seasE, swamp, swampE, sanguinesti, holySanguinesti, thammaron, accursed, warped)
}
