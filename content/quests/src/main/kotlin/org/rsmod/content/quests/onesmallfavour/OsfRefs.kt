package org.rsmod.content.quests.onesmallfavour

import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences

// Every cache ref One Small Favour uses (re-check after cache updates).

internal object OsfNpcs : NpcReferences() {
    val yanni = find("shiloantiques")
    val foresters = listOf(find("jungleforester_m"), find("jungleforester_f"))
    val shanks = find("captain_shanks")
    val brian = find("brian")
    val aggies = listOf(find("aggie_1op"), find("aggie_2ops"))
    val johanhus = find("favour_johanhus_ulsbrecht")
    val fred = find("fred_the_farmer")
    val seth = find("favour_seth_groats")
    val horvik = find("horvik_the_armourer")
    val apothecary = find("apothecary")
    val tassie = find("favour_tassie_slipcast")
    val hammerspike = find("favour_hammerspike_stoutbeard")
    val gang =
        listOf(find("favour_gangster_dwarf"), find("favour_gangster_dwarf_2"), find("favour_gangster_dwarf_3"))
    val sanfew = find("sanfew")
    /** Captain Bleemadge's `pilot_white_wolf` multinpc children (Talk-to is op3 on each). */
    val bleemadges =
        listOf(
            find("pilot_white_wolf_base"),
            find("pilot_white_wolf_grandtree"),
            find("pilot_white_wolf_karamja"),
            find("pilot_white_wolf_al_kharid"),
            find("pilot_white_wolf_varrock"),
            find("pilot_white_wolf_ogre"),
            find("pilot_white_wolf_ape"),
        )
    val arhein = find("arhein")
    val farsight = find("favour_phantuwti_farsight")
    val crompertys = listOf(find("cromperty_pre_diary"), find("cromperty_post_diary"))
    val tindel = find("tindel_marchant")
    /** Rantz's `rantz` multinpc children (as Big Chompy Bird Hunting registers them). */
    val rantzes = listOf(find("rantz_pre_quest"), find("rantz_post_quest"))
    /** Gnormadium's `gnormadium_avlafrim` children at the Feldip landing strip. */
    val gnormadiums = listOf(find("gnormadium_avlafrim_talk"), find("gnormadium_avlafrim_glider"))
    val slagilith = find("slagilith")
    val petra = find("favour_petra")
}

internal object OsfQueues : QueueReferences() {
    /** The game's queue for a hit on its way to an npc. */
    val hit = find("hit")
}

internal object OsfObjs : ObjReferences() {
    /** OSRS Wiki: always, in the quest. */
    val slagilith_drops = listOf(find("adamantite_ore"), find("uncut_diamond"), find("uncut_ruby"))
    val blunt_axe = find("favour_jungleforesteraxe_blunt")
    val sharp_axe = find("favour_jungleforesteraxe_sharp")
    val mahogany = find("favour_mahogany_log")
    val tincture = find("favour_herbal_tincture")
    val salts = find("favour_breathing_salts")
    val airtight_pot = find("favour_airtight_pot")
    val chicken_cage = find("favour_chicken_cage")
    val pigeon_cages = listOf(find("pigeons"), find("pigeoncage"))
    val stodgy = find("favour_matress_stodgy")
    val comfy = find("favour_matress_comfy")
    val iron_oxide = find("favour_iron_oxide")
    val rock_scroll = find("favour_animate_rock")
    val weather_report = find("favour_weather_report")
    val ornament_broken = find("favour_ornament_broken")
    val ornament = find("favour_ornament_fixed")
    val directionals_broken = find("favour_directionals_broken")
    val directionals = find("favour_directionals_fixed")
    val pillar_broken = find("favour_pillar_broken")
    val pillar = find("favour_pillar_fixed")
    val key_ring = find("favour_key_ring")
    val lamp = find("thosf_reward_lamp")

    val potlid = find("potlid")
    val pot = find("pot_empty")
    val softclay = find("softclay")
    val steel_bar = find("steel_bar")
    val bronze_bar = find("bronze_bar")
    val iron_bar = find("iron_bar")
    val hammer = find("hammer")
    val chisel = find("chisel")
    val coins = find("coins")
    val crushed_gem = find("crushed_gemstone")

    val uncut_sapphire = find("uncut_sapphire")
    val uncut_opal = find("uncut_opal")
    val uncut_red_topaz = find("uncut_red_topaz")
    val uncut_jade = find("uncut_jade")
    val sapphire = find("sapphire")
    val opal = find("opal")
    val red_topaz = find("red_topaz")
    val jade = find("jade")

    /* The guthix rest tea. */
    val cup_empty = find("cup_empty")
    val cup_water = find("cup_water")
    val cup_hot_water = find("cup_hot_water")
    val bowl_empty = find("bowl_empty")
    val bowl_water = find("bowl_water")
    val bowl_hot_water = find("bowl_hot_water")
    val guam = find("guam_leaf")
    val harralander = find("harralander")
    val marrentill = find("marentill")
    val ruined_tea = find("favour_herbtea_ruined")
    val tea_h = find("favour_cup_harralander")
    val tea_g = find("favour_cup_guam")
    val tea_m = find("favour_cup_marrentill")
    val tea_hm = find("favour_cup_harralander_marrentill")
    val tea_hg = find("favour_cup_harralander_guam")
    val tea_gg = find("favour_cup_guam_guam")
    val tea_gm = find("favour_cup_guam_marrentill")
    val tea_hmg = find("favour_cup_harralander_marrentill_guam")
    val tea_ggm = find("favour_cup_guam_guam_marrentill")
    val tea_ggh = find("favour_cup_guam_guam_harralander")
    /** Guthix rest, 4 doses first. */
    val guthix_rests =
        listOf(
            find("cup_guthix_rest_4"),
            find("cup_guthix_rest_3"),
            find("cup_guthix_rest_2"),
            find("cup_guthix_rest_1"),
        )

    /** The keys the steel key ring holds (OSRS Wiki "Steel key ring"), in bit order of `osf_keyring`. */
    val ring_keys =
        listOf(
            find("elid_key"),
            find("elemental_workshop_key"),
            find("zqbonekey"),
            find("edgevilledungeonkey"),
            find("hauntedmine_reward_key"),
            find("dusty_key"),
            find("makinghistory_key"),
            find("melzarkey"),
            find("metal_key"),
            find("mourning_excavation_key"),
            find("ikov_shinykey"),
            find("phoenixkey2"),
            find("thgoodminekey"),
        )
}

internal object OsfLocs : LocReferences() {
    val sculpture = find("favour_lady_in_wall")
    /** `osf_weathervane`'s child while `weathervanefixed` is 0. */
    val vane = find("favour_weathervane_broken")
    val roof_ladder = find("favour_seer_ladder")
    val roof_trapdoor = find("favour_roof_trapdoor")
    /** The landing lights' child while `all_lights_fixed` is 0 (all eight `osf_multi_landinglight_*`). */
    val light = find("favour_landinglight_broken")
    /** `ham_multi_trapdoor`'s children (varbit `ham_thief`). */
    val ham_trapdoors = listOf(find("osf_trapdoor_closed"), find("osf_trapdoor_open"))
    val ham_ladder = find("osf_ham_ladder")
}

internal object OsfVarps : VarpReferences() {
    /** Cache quest varp (416); db end state 285. */
    val quest = find("onesmallfavour")
    /** Custom (65992): the steel key ring's keys, one bit per [OsfObjs.ring_keys] entry. */
    val keyring = find("osf_keyring")
    /** Custom (65684): our exact stage while the quest varp holds Quest Helper's (QH sync). */
    val step = find("osf_step")
}

internal object OsfVarpBuilds : VarpBuilder() {
    init {
        build("osf_keyring")
        build("osf_step")
    }
}

/** Bits of the cache varp `onesmallfavourmulti` (bits 19 and 31 belong to other content). */
internal object OsfVarBits : VarBitReferences() {
    val bought_topaz_1 = find("osf_bought1topaz")
    val bought_topaz_2 = find("osf_bought2topaz")
    val bought_opals = find("osf_boughtopals")
    val bought_jades = find("osf_boughtjades")
    val pillar_fixed = find("rotatingpillarfixed")
    val directionals_fixed = find("directionalsfixed")
    val ornament_fixed = find("ornamentfixed")
    val all_lights_fixed = find("all_lights_fixed")
    val vane_fixed = find("weathervanefixed")
    val lamps_used = find("reward_lamps_used")

    /** Light 1 and 2 of each gem: (taken, fixed). */
    val jade = listOf(find("jadelight1_taken") to find("jadelight1_fixed"), find("jadelight2_taken") to find("jadelight2_fixed"))
    val topaz =
        listOf(find("topazlight1_taken") to find("topazlight1_fixed"), find("topazlight2_taken") to find("topazlight2_fixed"))
    val opal = listOf(find("opallight1_taken") to find("opallight1_fixed"), find("opallight2_taken") to find("opallight2_fixed"))
    val sapphire =
        listOf(
            find("sapphirelight1_taken") to find("sapphirelight1_fixed"),
            find("sapphirelight2_taken") to find("sapphirelight2_fixed"),
        )
}
