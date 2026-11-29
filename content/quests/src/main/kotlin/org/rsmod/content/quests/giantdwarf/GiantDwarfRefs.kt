package org.rsmod.content.quests.giantdwarf

import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences

// Every cache ref The Giant Dwarf uses (re-check after cache updates).

internal object GdNpcs : NpcReferences() {
    /** The docks boatman's multi (`giantdwarf_quest` 0: this pre-quest child, Talk-to only). */
    val boatman_mines = find("dwarf_city_boatman_mines")
    val boatman_prequest = find("dwarf_city_boatman_mines_prequest")
    val veldaban = find("dwarf_city_black_guard_leader")
    val berserker = find("dwarf_city_berserker1")
    val blasidar = find("dwarf_city_shop_sculpture")
    /** Riki's multi on `giantdwarf_model_state` (bits: 1 boots, 2 clothes, 4 axe; 7 finished). */
    val riki_multi = find("dwarf_city_shop_sculpture_model_multi")
    val riki = find("dwarf_city_shop_sculpture_model")
    val vermundi = find("dwarf_city_shop_cloth_poor")
    val librarian = find("dwarf_city_librarian")
    val saro = find("dwarf_city_shop_armour")
    val dromund = find("dwarf_city_excentric_dwarf")
    val dromunds_cat = find("dwarf_city_guarding_cat")
    val santiri = find("dwarf_city_shop_weapons")
    val thurgo = find("thurgo")
    val reldo = find("reldo")

    /** In company order (the `giantdwarf_*_company` varbit value is the index + 1). */
    val secretaries =
        listOf(
            find("dwarf_city_secretary_purple_pewter"),
            find("dwarf_city_secretary_yellow_fortune"),
            find("dwarf_city_secretary_blue_opal"),
            find("dwarf_city_secretary_green_gemstone"),
            find("dwarf_city_secretary_white_chisel"),
            find("dwarf_city_secretary_silver_cog"),
            find("dwarf_city_secretary_brown_engine"),
        )
    val directors =
        listOf(
            find("dwarf_city_director_purple_pewter"),
            find("dwarf_city_director_yellow_fortune"),
            find("dwarf_city_director_blue_opal"),
            find("dwarf_city_director_green_gemstone"),
            find("dwarf_city_director_white_chisel"),
            find("dwarf_city_director_silver_cog"),
            find("dwarf_city_director_brown_engine"),
        )
    /** Red Axe multis on `giantdwarf_red_axe_gone` (0: these children). */
    val red_axe_secretary_multi = find("dwarf_city_secretary_red_axe_multi")
    val red_axe_secretary = find("dwarf_city_secretary_red_axe")
    val red_axe_director_multi = find("dwarf_city_director_red_axe_multi")
    val red_axe_director = find("dwarf_city_director_red_axe")
}

internal object GdLocs : LocReferences() {
    val bookcase_ladder = find("dwarf_keldagrim_bookcase_ladder")
    val spinning_machine = find("dwarf_keldagrim_spinning_machine")
}

internal object GdObjs : ObjReferences() {
    val book = find("dwarf_library_book")
    val clothes = find("dwarf_clothes")
    val left_boot = find("dwarf_perfect_left_boot")
    val right_boot = find("dwarf_perfect_right_boot")
    val boots = find("dwarf_perfect_pair_of_boots")
    val axe_old = find("dwarf_battleaxe_old")
    /** Thurgo's work without the sapphires. */
    val axe_sharpened = find("dwarf_battleaxe_sharpened")
    /** Sapphires on the hilt, blade still blunt. */
    val axe_sapphires = find("dwarf_battleaxe_sapphires")
    val axe_new = find("dwarf_battleaxe_new")
    val axes = listOf(axe_old, axe_sharpened, axe_sapphires, axe_new)
    val meeting_notes = find("dwarf_meeting_notes1")

    val coins = find("coins")
    val coal = find("coal")
    val tinderbox = find("tinderbox")
    val iron_bar = find("iron_bar")
    val sapphire = find("sapphire")
    val redberry_pie = find("redberry_pie")
    /** The Wiki: most logs work (not arctic pine, redwood or coloured logs). */
    val logs =
        listOf(
            find("logs"),
            find("oak_logs"),
            find("willow_logs"),
            find("teak_logs"),
            find("maple_logs"),
            find("mahogany_logs"),
            find("yew_logs"),
            find("magic_logs"),
            find("achey_tree_logs"),
        )
    val ham =
        listOf(
            find("ham_shirt"),
            find("ham_robe"),
            find("ham_hood"),
            find("ham_cloak"),
            find("ham_badge"),
            find("ham_gloves"),
            find("ham_boots"),
        )

    /** Secretary errands, in the Wiki placeholder's order. */
    val ores =
        listOf(
            find("copper_ore"),
            find("tin_ore"),
            find("clay"),
            find("iron_ore"),
            find("silver_ore"),
            coal,
            find("gold_ore"),
            find("mithril_ore"),
        )
    /** Director errands, in the Wiki placeholder's order. */
    val bars =
        listOf(
            find("bronze_bar"),
            iron_bar,
            find("steel_bar"),
            find("silver_bar"),
            find("gold_bar"),
            find("mithril_bar"),
        )
}

internal object GdVarBits : VarBitReferences() {
    val quest = find("giantdwarf_quest")
    val veldaban_introduced = find("giantdwarf_veldaban_introduced")
    val sculptor_introduced = find("giantdwarf_sculptor_introduced")
    /** 1 while the statue lies in pieces (top and bottom hidden). */
    val statue_invis = find("giantdwarf_statue_invis")
    val model_state = find("giantdwarf_model_state")
    /** The statue head: 0 King Alvis, 1-7 the chosen company. */
    val original_company = find("giantdwarf_original_company")
    /** The company the player works for (1-7, company order). */
    val current_company = find("giantdwarf_current_company")
    val pie_given = find("giantdwarf_pie_given")
    val vermundi_givenbook = find("giantdwarf_vermundi_givenbook")
    val axe_fixed_once = find("giantdwarf_player_had_completely_fixed_axe_at_least_once")
    val gotpair = find("giantdwarf_gotpair")
}

internal object GdVarps : VarpReferences() {
    /**
     * Server varp (65997): bits 0-12 progress flags ([GdFlags]), 16-23 the company score (Wiki:
     * +20 per secretary errand, +12 per director errand, -2 per refused or failed one).
     */
    val progress = find("gd_progress")
}

internal object GdVarpBuilds : VarpBuilder() {
    init {
        build("gd_progress")
    }
}
