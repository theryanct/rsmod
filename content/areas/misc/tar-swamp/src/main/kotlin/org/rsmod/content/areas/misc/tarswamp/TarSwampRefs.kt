package org.rsmod.content.areas.misc.tarswamp

import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.obj.ObjType

object TarSwampLocs : LocReferences() {
    /** The choppable sulliuscep (each `fossil_cep_multiN` shows it at its own `fossil_cep` value). */
    val cep_grown = find("fossil_cep_grown")
    /** The six placed sulliuscep spots, in `fossil_cep` order (multiN shows `fossil_cep_grown` at N-1). */
    val cep_spots: List<LocType> = (1..6).map { find("fossil_cep_multi$it") }
    val mud_pit = find("fossil_mushroom_bed_empty")
    val mud_pit_multi = find("fossil_mushroom_bed_multi")
    val vines = find("fossil_flora_swamp_tarpit_obstacle_01_active")
    val tendrils = find("fossil_flora_swamp_tarpit_obstacle_02_active")
    val thick_vine = find("fossil_flora_swamp_tarpit_obstacle_03_active")
    val thick_vines = find("fossil_flora_swamp_tarpit_obstacle_04_pass_active")
    /** Chopped versions (Wiki "Thick vines (Tar Swamp)" infobox ids 30647 / 30649). */
    val thick_vine_stump = find("fossil_flora_swamp_tarpit_obstacle_03_stumps_active")
    val thick_vines_stump = find("fossil_flora_swamp_tarpit_obstacle_04_stumps_active")
    val bellshroom = find("fossil_flora_swamp_bellshroom")
    val bellshroom_exit = find("fossil_flora_swamp_bellshroom_return")
    val trunk = find("fossil_flora_swamp_fallen_trunk")
}

object TarSwampNpcs : NpcReferences() {
    val hoop_snake = find("fossil_hoopsnake")
    val hoop_snake_stunned = find("fossil_hoopsnake_stunned")
    val charles = find("fossil_swamp_corrupted_archaeologist")
}

object TarSwampObjs : ObjReferences() {
    val mushroom = find("bittercap_mushroom")
    val mort_myre_fungus = find("mortmyremushroom")
    val sulliuscep_cap = find("fossil_sulliuscep_cap")
    val numulite = find("fossil_numulite")
    val small_fossil = find("fossil_small_unid")
    val medium_fossil = find("fossil_medium_unid")
    val large_fossil = find("fossil_large_unid")
    val rare_fossil = find("fossil_rare_unid")
    val proboscis = find("mosquito_proboscis")
    /** Fungicide spray by charges left: index 0 is the empty spray, index 10 the full one. */
    val sprays: List<ObjType> = (0..10).map { find("slayer_spray_pump_$it") }
    val hoop_snake = find("fossil_hoopsnake")
    val diary = find("fossil_swamp_diary")
    val breadcrumbs = find("hundred_pirate_breadcrumbs")
    val rake = find("rake")
    val bronze_axe = find("bronze_axe")
    val bronze_axe_2h = find("bronze_axe_2h")
}

object TarSwampSeqs : SeqReferences() {
    val rake = find("farming_raking")
}

object TarSwampVarBits : VarBitReferences() {
    /** Which of the six sulliusceps is grown (bits of the Perm varp `fossil_perm_transmit`). */
    val cep = find("fossil_cep")
    /** 1 = the mud pit holds a Mushy Bed (also in `fossil_perm_transmit`). */
    val mushroom_bed = find("fossil_mushroom_bed")
}
