package org.rsmod.content.other.special.weapons.configs

import org.rsmod.api.config.refs.params
import org.rsmod.api.type.editors.obj.ObjEditor
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.content.other.special.weapons.magic.PoweredStaffSpecs

object PoweredStaffObjs : ObjReferences() {
    val tots = find("tots")
    val tots_orn = find("tots_orn")
    val tots_charged = find("tots_charged")
    val tots_uncharged = find("tots_uncharged")
    val tots_charged_orn = find("tots_charged_orn")
    val tots_uncharged_orn = find("tots_uncharged_orn")
    val tots_i_charged = find("tots_i_charged")
    val tots_i_uncharged = find("tots_i_uncharged")
    val tots_i_charged_orn = find("tots_i_charged_orn")
    val tots_i_uncharged_orn = find("tots_i_uncharged_orn")
    val toxic_tots_charged = find("toxic_tots_charged")
    val toxic_tots_uncharged = find("toxic_tots_uncharged")
    val toxic_tots_charged_orn = find("toxic_tots_charged_orn")
    val toxic_tots_uncharged_orn = find("toxic_tots_uncharged_orn")
    val toxic_tots_i_charged = find("toxic_tots_i_charged")
    val toxic_tots_i_uncharged = find("toxic_tots_i_uncharged")
    val toxic_tots_i_charged_orn = find("toxic_tots_i_charged_orn")
    val toxic_tots_i_uncharged_orn = find("toxic_tots_i_uncharged_orn")
    val sang = find("sanguinesti_staff")
    val sang_uncharged = find("sanguinesti_staff_uncharged")
    val sang_or = find("sanguinesti_staff_or")
    val sang_uncharged_or = find("sanguinesti_staff_uncharged_or")
    val thammaron = find("wild_cave_sceptre_charged")
    val thammaron_uncharged = find("wild_cave_sceptre_uncharged")
    val thammaron_a = find("wild_cave_sceptre_charged_recol")
    val thammaron_a_uncharged = find("wild_cave_sceptre_uncharged_recol")
    val accursed = find("wild_cave_accursed_charged")
    val accursed_uncharged = find("wild_cave_accursed_uncharged")
    val accursed_a = find("wild_cave_accursed_charged_recol")
    val accursed_a_uncharged = find("wild_cave_accursed_uncharged_recol")
    val warped = find("warped_sceptre")
    val warped_uncharged = find("warped_sceptre_uncharged")

    val death_rune = find("deathrune")
    val chaos_rune = find("chaosrune")
    val fire_rune = find("firerune")
    val earth_rune = find("earthrune")
    val blood_rune = find("bloodrune")
    val coins = find("coins")
    val zulrah_scales = find("snakeboss_scale")
    val revenant_ether = find("wild_cave_shard")
}

object PoweredStaffSeqs : SeqReferences() {
    val cast = find("human_castwave_staff")
    val warped_cast = find("pog_warped_sceptre_attack")
}

object PoweredStaffSpots : SpotanimReferences() {
    val seas_cast = find("slayer_tots_casting")
    val seas_travel = find("slayer_tots_projectile")
    val seas_impact = find("slayer_tots_impact")
    val swamp_cast = find("toxic_tots_casting")
    val swamp_travel = find("toxic_tots_projectile")
    val swamp_impact = find("toxic_tots_impact")
    val sang_cast = find("sanguinesti_staff_casting")
    val sang_travel = find("sanguinesti_staff_travel")
    val sang_impact = find("sanguinesti_staff_impact")
    val sang_heal = find("sanguinesti_staff_heal")
    val sang_or_cast = find("sanguinesti_staff_casting_justiciar")
    val sang_or_travel = find("sanguinesti_staff_travel_justiciar")
    val sang_or_impact = find("sanguinesti_staff_impact_justiciar")
    val sang_or_heal = find("sanguinesti_staff_heal_justiciar")
    val thammaron_travel = find("spells_thammaron01_travel01")
    val warped_cast = find("vfx_warped_sceptre_cast")
    val warped_travel = find("vfx_warped_sceptre_projectile_projectile")
    val warped_impact = find("vfx_warped_sceptre_projectile_impact")
}

/** Charged <-> uncharged params, which ObjChargeManager swaps on the first / last charge. */
internal object PoweredStaffObjEditor : ObjEditor() {
    init {
        for (spec in PoweredStaffSpecs.all) {
            for ((charged, uncharged) in spec.variants) {
                edit(charged) { param[params.uncharged_variant] = uncharged }
                edit(uncharged) { param[params.charged_variant] = charged }
            }
        }
    }
}
