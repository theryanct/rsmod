package org.rsmod.content.quests.enakhraslament

import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences

// Every cache ref Enakhra's Lament uses (re-check after cache updates).

internal object ElNpcs : NpcReferences() {
    /** Every Lazim multinpc shows this child (on `enakh_where_is_lazim` 0..2; the altar one is unused). */
    val lazim = find("enakh_lazim")
    val lazim_surface = find("enakh_lazim_statue_east_multinpc")
    val lazim_statue = find("enakh_lazim_fallen_statue_east_multinpc")
    val lazim_pedestal = find("enakh_lazim_pedestal_multinpc")
    val pentyn = find("enakh_pentyn")
    /** The first Boneguard (top floor); its multinpc shows the bone pile from `enakh_quest` 50. */
    val boneguard_multi = find("enakh_boneguard_multinpc")
    val boneguard = find("enakh_boneguard")
    val bone_pile = find("enakh_bone_pile")
    /** Akthanakos as a Boneguard (`enakh_akthanakos_form` 0) and freed (1). */
    val akth_boneguard_multi = find("enakh_akthanakos_boneguard_multinpc")
    val akth_boneguard = find("enakh_akthanakos_boneguard")
    val akth_multi = find("enakh_akthanakos_multinpc")
    val akth_freed = find("enakh_akthanakos_freed")
    val enakhra_multi = find("enakh_enakhra_multinpc")
    val enakhra = find("enakh_enakhra_hooded")
    /** Spell targets: shown while their room bit is 0. */
    val fountain_multi = find("enakh_dummy_fountain_multinpc")
    val furnace_multi = find("enakh_dummy_furnace_multinpc")
    val knight = find("enakh_cutscene_knight")
}

internal object ElObjs : ObjReferences() {
    val chisel = find("chisel")
    val sandstone_tiny = find("enakh_sandstone_tiny")
    val sandstone_small = find("enakh_sandstone_small")
    val sandstone_medium = find("enakh_sandstone_medium")
    val sandstone_large = find("enakh_sandstone_large")
    val granite_medium = find("enakh_granite_medium")
    val block_32 = find("enakh_sandstone_huge_base+legs")
    val block_20 = find("enakh_sandstone_huge_body")
    val base = find("enakh_sandstone_crafted_base+legs")
    val body = find("enakh_sandstone_crafted_body")
    /** In `enakh_choose_statue_head` order (0 Lazim, 1 Zamorak, 2 Icthlarin, 3 camel). */
    val heads =
        listOf(
            find("enakh_statue_head_lazim"),
            find("enakh_statue_head_zamorak"),
            find("enakh_statue_head_icthlarin"),
            find("enakh_statue_head_camel"),
        )
    val sigil_z = find("enakh_sigil_z")
    val sigil_m = find("enakh_sigil_m")
    val sigil_r = find("enakh_sigil_r")
    val sigil_k = find("enakh_sigil_k")
    val arm_left = find("enakh_arm_left")
    val arm_right = find("enakh_arm_right")
    val leg_left = find("enakh_leg_left")
    val leg_right = find("enakh_leg_right")
    val mould = find("enakh_camel_mould_positive")
    val akth_head = find("enakh_stone_head_akthanakos")
    val camel_mask = find("enakh_camel_mask")
    val camulet = find("camulet")
    val soft_clay = find("softclay")
    val tinderbox = find("tinderbox")
    val logs = find("logs")
    val oak_logs = find("oak_logs")
    val willow_logs = find("willow_logs")
    val maple_logs = find("maple_logs")
    val lit_candle = find("lit_candle")
    val coal = find("coal")
    val big_bones = find("big_bones")
    val coins = find("coins")
    /** A bucket of Ugthanki dung (recharges the Camulet). */
    val dung = find("feud_camel_pooh_bucket")
    val bucket = find("bucket_empty")
    val spell_fire_bolt = find("35_fire_bolt")
    val spell_fire_blast = find("59_fire_blast")
    val spell_fire_wave = find("75_fire_wave")
    val spell_fire_surge = find("95_fire_surge")
    val spell_wind_bolt = find("17_wind_bolt")
    val spell_wind_blast = find("41_wind_blast")
    val spell_wind_wave = find("62_wind_wave")
    val spell_wind_surge = find("81_wind_surge")
    val spell_crumble = find("39_crumble_undead")

    /* Pentyn's food (Wiki transcript reactions). */
    val bread = find("bread")
    val cake = find("cake")
    val chocolate_cake = find("chocolate_cake")
    val pizzas = listOf(find("plain_pizza"), find("meat_pizza"), find("anchovie_pizza"), find("pineapple_pizza"))
    val pies =
        listOf(
            find("apple_pie"),
            find("redberry_pie"),
            find("meat_pie"),
            find("garden_pie"),
            find("fish_pie"),
            find("admiral_pie"),
            find("wild_pie"),
            find("summer_pie"),
            find("mushroom_pie"),
            find("botanical_pie"),
            find("dragonfruit_pie"),
        )
    val potato_baked = find("potato_baked")
    val potatoes_topped =
        listOf(
            find("potato_butter"),
            find("potato_cheese"),
            find("potato_chilli+carne"),
            find("potato_egg+tomato"),
            find("potato_mushroom+onion"),
            find("potato_tuna+sweetcorn"),
        )
    val cabbage = find("cabbage")
    val half_eaten =
        listOf(
            find("partial_cake"),
            find("cake_slice"),
            find("partial_chocolate_cake"),
            find("chocolate_slice"),
            find("half_plain_pizza"),
            find("half_meat_pizza"),
            find("half_anchovie_pizza"),
            find("half_pineapple_pizza"),
            find("half_a_meat_pie"),
            find("half_a_redberry_pie"),
            find("half_an_apple_pie"),
            find("half_garden_pie"),
            find("half_fish_pie"),
            find("half_admiral_pie"),
            find("half_wild_pie"),
            find("half_summer_pie"),
        )
}

internal object ElLocs : LocReferences() {
    /** The surface statue (multiloc on `enakh_statue_multivar`: 0 flat ground ... 28+ the hole). */
    val statue = find("enakh_statue_east_multiloc")
    val fallen_statue = find("enakh_fallen_statue_east_multiloc")
    /** The middle-floor pedestal (multiloc on `enakh_pedestal_multivar`: head bit + room globes). */
    val pedestal = find("enakh_pedestal_multiloc")
    val magic_wall = find("enakh_magic_wall")
    val sand_pile = find("enakh_temple_sand_pile")
    val door_left_arm = find("enakh_door_left_arm")
    val door_right_arm = find("enakh_door_right_arm")
    val door_left_leg = find("enakh_door_left_leg")
    val door_right_leg = find("enakh_door_right_leg")
    val door_z = find("enakh_door_z_sigil")
    val door_m = find("enakh_door_m_sigil")
    val door_r = find("enakh_door_r_sigil")
    val door_k = find("enakh_door_k_sigil")
    val pedestal_z = find("enakh_pedestal_sigil_z")
    val pedestal_m = find("enakh_pedestal_sigil_m")
    val pedestal_r = find("enakh_pedestal_sigil_r")
    val pedestal_k = find("enakh_pedestal_sigil_k")
    /** Brazier multilocs 1-6 (logs, oak, willow, maple, candle, coal). */
    val braziers =
        listOf(
            find("enakh_brazier_1_multiloc"),
            find("enakh_brazier_2_multiloc"),
            find("enakh_brazier_3_multiloc"),
            find("enakh_brazier_4_multiloc"),
            find("enakh_brazier_5_multiloc"),
            find("enakh_brazier_6_multiloc"),
        )
    /** Every brazier child with Investigate (loc ops key on the visible child). */
    val brazier_children =
        listOf(
            find("enakh_brazier_log_remains"),
            find("enakh_brazier_coal_remains"),
            find("enakh_brazier_wax"),
            find("enakh_brazier_normal_lit"),
            find("enakh_brazier_oak_lit"),
            find("enakh_brazier_willow_lit"),
            find("enakh_brazier_maple_lit"),
            find("enakh_brazier_candle_lit"),
            find("enakh_brazier_coal_lit"),
        )
    val wall_r = find("enakh_largewall_r_multiloc")
    val wall_l = find("enakh_largewall_l_multiloc")
    /** The rubble children with Take-rock (multiloc on `enakh_rubble_limit`). */
    val rubble = listOf(find("enakh_rubblepile_3bricks"), find("enakh_rubblepile_2bricks"), find("enakh_rubblepile_1brick"))
}

internal object ElVarBits : VarBitReferences() {
    /** Quest Helper's statue sub-steps (QH sync): Lazim asked for the body / let you choose the head. */
    val body_blurb = find("enakh_lazim_statue_body_blurb")
    val head_blurb = find("enakh_lazim_statue_head_blurb")
    /** Quest Helper's 'talked to Lazim inside the temple' (`startedTemple`). */
    val reallyamage = find("enakh_lazim_reallyamage")
    /** The cache quest varbit (bits 0-6 of `enakh_quest_expositbits`); db end state 70. */
    val quest = find("enakh_quest")
    val carrying_stone = find("enakh_lazim_carrying_stone")
    val choose_head = find("enakh_choose_statue_head")
    val handed_head = find("enakh_lazim_handedoverhead")
    val questend_smackdown = find("enakh_lazim_questend_smackdown")
    val seen_larger_boneguard = find("enakh_player_seen_larger_boneguard")
    val helps_akthanakos = find("enakh_player_helps_akthanakos")
    val camulet_charge = find("enakh_camulet_charge")
    val pedestal = find("enakh_pedestal_multivar")
    val blood_room = find("enakh_blood_room")
    val ice_room = find("enakh_ice_room")
    val smoke_room = find("enakh_smoke_room")
    val shadow_room = find("enakh_shadow_room")
    val pedestal_head = find("enakh_pedestal_head")
    val braziers =
        listOf(
            find("enakh_brazier_1_multivar"),
            find("enakh_brazier_2_multivar"),
            find("enakh_brazier_3_multivar"),
            find("enakh_brazier_4_multivar"),
            find("enakh_brazier_5_multivar"),
            find("enakh_brazier_6_multivar"),
        )
    val fallen_statue = find("enakh_fallen_statue_multivar")
    val left_arm_taken = find("enakh_left_arm_taken")
    val right_arm_taken = find("enakh_right_arm_taken")
    val left_leg_taken = find("enakh_left_leg_taken")
    val right_leg_taken = find("enakh_right_leg_taken")
    val statue = find("enakh_statue_multivar")
    val boulder_n = find("enakh_boulder_n_multivar")
    val boulder_e = find("enakh_boulder_e_multivar")
    val boulder_s = find("enakh_boulder_s_multivar")
    val boulder_w = find("enakh_boulder_w_multivar")
    val largewall = find("enakh_largewall_multivar")
    val where_is_lazim = find("enakh_where_is_lazim")
    val enakhra_form = find("enakh_enakhra_form")
    val akthanakos_form = find("enakh_akthanakos_form")
    val left_armlock = find("enakh_left_armlock")
    val right_armlock = find("enakh_right_armlock")
    val left_leglock = find("enakh_left_leglock")
    val right_leglock = find("enakh_right_leglock")
    val z_door = find("enakh_z_door")
    val m_door = find("enakh_m_door")
    val r_door = find("enakh_r_door")
    val k_door = find("enakh_k_door")
    val all_sigillocks = find("enakh_all_sigillocks")
    val seen_pedestal = find("enakh_seen_pedestal")
    val wrong_head_on_pedestal = find("enakh_used_wrong_head_on_pedestal")
    val wall_needs_trimming = find("enakh_largewall_needs_trimming")
    /** Bits 5-7 of `agilityarena_varbit` (write only through this varbit). */
    val rubble_limit = find("enakh_rubble_limit")
    val protect_from_melee = find("prayer_protectfrommelee")
}

internal object ElComponents : ComponentReferences() {
    val fire_bolt = find("magic_spellbook:fire_bolt")
    val fire_blast = find("magic_spellbook:fire_blast")
    val fire_wave = find("magic_spellbook:fire_wave")
    val fire_surge = find("magic_spellbook:fire_surge")
    val wind_bolt = find("magic_spellbook:wind_bolt")
    val wind_blast = find("magic_spellbook:wind_blast")
    val wind_wave = find("magic_spellbook:wind_wave")
    val wind_surge = find("magic_spellbook:wind_surge")
    val crumble_undead = find("magic_spellbook:crumble_undead")
}

internal object ElSeqs : SeqReferences() {
    val chisel = find("enakh_player_chisel")
    val cast = find("human_caststrike")
    val teleport = find("human_castteleport")
}

internal object ElVarps : VarpReferences() {
    /**
     * Server varp (65682): our statue sub-step (1-8) while the quest is on Quest Helper's 10. QH
     * reads the cache varbits (statue multivar, body/head blurbs) plus items; this keeps which
     * block Lazim already handed over and the head being carved.
     */
    val statue_step = find("enakh_statue_step")
}

internal object ElVarpBuilds : VarpBuilder() {
    init {
        build("enakh_statue_step")
    }
}
