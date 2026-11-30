package org.rsmod.content.quests.forgettabletale

import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences

// Every cache ref Forgettable Tale... uses (re-check after cache updates).

internal object FtNpcs : NpcReferences() {
    val veldaban = find("dwarf_city_black_guard_leader")
    /** Multi on `keldagrim_kebab_status` (0: [drunken_dwarf], the one with Talk-to). */
    val drunken_dwarf_multi = find("dwarf_city_drunken_dwarf_multi")
    val drunken_dwarf = find("dwarf_city_drunken_dwarf")
    val barmaid = find("dwarf_city_barmaid_poor")
    val barman = find("dwarf_city_barman_rich")
    val rowdy_dwarf = find("dwarf_city_rowdy_dwarf")
    val khorvak = find("dwarfrock_engineer2")
    val gauss = find("dwarf_city_dwarf_man6")
    val rind = find("dwarf_city_gardener_dwarf")
    val elstan = find("elstan")
    /** Both station conductors (2919,10180 and 2936,10181) are this type. */
    val conductor = find("dwarf_city_train_conductor1")

    /* Cutscene speakers (chatheads only). */
    val director_cutscene = find("forget_redaxe_director_cutscene")
    val henchman_cutscene = find("forget_redaxe_henchman_cutscene")
    val shaman_cutscene = find("forget_redaxe_shaman_cutscene")
    val gnome_emissary = find("forget_cutscene_gnome_emissary")
    val patron1 = find("forget_cutscene_patron1")
    val patron2 = find("forget_cutscene_patron2")
    val patron3 = find("forget_cutscene_patron3")
    val drunken_dwarf_cutscene = find("forget_cutscene_drunken_dwarf")
}

internal object FtLocs : LocReferences() {
    /** The tunnel's boards: multi on `forget_boarding_removed` (1: gone). */
    val boarded_door = find("keldagrim_boardedupdoor_multi")
    /** The cart this server places on the tunnel track in Keldagrim (Ride into the tunnel). */
    val keldagrim_cart = find("forget_train_return_cart")
    /** The chasm's cart (1864,4957,1): Ride / Return. */
    val chasm_cart = find("forget_train_cart")
    val machinery = find("keldagrim_track_junction_control_box")
    val card_box = find("keldagrim_track_junction_card_box")
    val chasm_entrance = find("forget_puzzle_entrance")
    val story_prev = find("forget_story_exit_prev")
    val story_next = find("forget_story_exit_next")
    val crate_admin = find("forget_metal_crate_withpapers1")
    val crate_letter = find("forget_metal_crate_withpapers2")
    val crate_report = find("forget_metal_crate_withpapers3")
    val bookcase = find("dwarf_keldagrim_metal_bookcase")
}

internal object FtObjs : ObjReferences() {
    val beer = find("beer")
    val beer_glass = find("beer_glass")
    val dwarven_stout = find("dwarven_stout")
    val mature_dwarven_stout = find("mature_dwarven_stout")
    val kebab = find("kebab")
    val seed = find("kelda_hop_seed")
    val hops = find("kelda_hops")
    val stout = find("kelda_stout")
    val letter = find("forget_gardener_letter")
    val marrentill_seed = find("marrentill_seed")
    /** Square stones: yellow (turn right / lower track) and green (turn left / upper track). */
    val stone_yellow = find("turnright_trackjunction_control_card")
    val stone_green = find("turnleft_trackjunction_control_card")

    /** The rowdy dwarf's requests (Wiki list), with how he names them. */
    val rowdy: List<Pair<String, List<org.rsmod.game.type.obj.ObjType>>> =
        listOf(
            "an acne potion" to listOf(find("acne_potion")),
            "an amulet mould" to listOf(find("amulet_mould")),
            "an anchovy pizza" to listOf(find("anchovie_pizza")),
            "some ashes" to listOf(find("ashes")),
            "a banana" to listOf(find("banana")),
            "some bat bones" to listOf(find("bat_bones")),
            "some broken glass" to listOf(find("broken_glass")),
            "a bucket of camel poo" to listOf(find("feud_camel_pooh_bucket")),
            "a burnt chicken" to listOf(find("burnt_chicken")),
            "a cabbage" to listOf(find("cabbage")),
            "an eye patch" to listOf(find("eye_patch")),
            "a fake beard" to listOf(find("feud_karidian_fakebeard")),
            "a flyer" to listOf(find("flier")),
            "a king worm" to listOf(find("king_worm")),
            "a pink skirt" to listOf(find("pink_skirt")),
            "a potato" to listOf(find("potato")),
            "a red cape" to listOf(find("red_cape")),
            "a spinning plate" to listOf(find("spinning_plate")),
            "some studded chaps" to listOf(find("studded_chaps")),
            "a steel dart" to listOf(find("steel_dart")),
            "some swamp tar" to listOf(find("swamp_tar")),
            "a toy horsey" to
                listOf(find("horsey_brown"), find("horsey_white"), find("horsey_black"), find("horsey_grey")),
            "some vampyre dust" to listOf(find("vampire_dust")),
            "a white apron" to listOf(find("white_apron")),
        )
}

internal object FtVarBits : VarBitReferences() {
    /** The quest state (8 bits; end state 140, the dbrow). */
    val quest = find("forget_quest")
    val farming = find("forget_farming")
    val boarding_removed = find("forget_boarding_removed")
    val beer_given = find("forget_beer_given")
    val seed2_given = find("forget_seed2_given")
    val seed3_given = find("forget_seed3_given")
    val seed4_given = find("forget_seed4_given")
    val seed2_told = find("forget_seed2_told")
    val seed3_told = find("forget_seed3_told")
    val seed4_told = find("forget_seed4_told")
    /** Rind's letter: 0 none, 1 carrying it, 2 delivered, 3 rewarded, 4 refused. */
    val gardener_task = find("forget_gardener_task")
    /** Room 4's three Red Axe documents. */
    val room4_bookcase = find("forget_room2_bookcase")
    val room4_letter = find("forget_room2_paper1")
    val room4_report = find("forget_room2_paper2")
    /** Room 2: the Red Axe conversation has been overheard. */
    val room2_heard = find("forget_room1_listening")
    /** The junctions of the open puzzle (0 none, 1 green, 2 yellow); `forget_if1` is switch a. */
    val switches =
        listOf(
            find("forget_if1"), find("forget_if2"), find("forget_if3"), find("forget_if4"),
            find("forget_if5"), find("forget_if6"), find("forget_if7"), find("forget_if8"),
            find("forget_if9"), find("forget_if10"), find("forget_if11"), find("forget_if12"),
            find("forget_if13"), find("forget_if14"), find("forget_if15"), find("forget_if16"),
            find("forget_if17"), find("forget_if18"), find("forget_if19"),
        )
    /** Unplaced stones the interface counts: yellow (`num_left`) and green (`num_right`). */
    val yellow_left = find("forget_num_left")
    val green_left = find("forget_num_right")
    /** The current chasm's boxes: the start box, the first and second platform boxes, the empty one. */
    val box_start = find("forget_start_emptied")
    val box1 = find("forget_box1_emptied")
    val box2 = find("forget_box2_emptied")
    val box_empty = find("forget_box3_emptied")
    /** The drunken dwarf's multi: 0 drunk, 1 eating his kebab. */
    val kebab_status = find("keldagrim_kebab_status")
}

internal object FtInterfaces : InterfaceReferences() {
    val puzzles = listOf(find("forget_puzzle1"), find("forget_puzzle2"), find("forget_puzzle3"))
}

internal object FtComponents : ComponentReferences() {
    val switches: List<List<org.rsmod.game.type.comp.ComponentType>> =
        listOf(
            ('a'..'h').map { find("forget_puzzle1:switch_$it") },
            ('a'..'l').map { find("forget_puzzle2:switch_$it") },
            ('a'..'s').map { find("forget_puzzle3:switch_$it") },
        )
    val ok = listOf(find("forget_puzzle1:ok_button"), find("forget_puzzle2:ok_button"), find("forget_puzzle3:ok_button"))
    val green_counter =
        listOf(
            find("forget_puzzle1:green_counter"),
            find("forget_puzzle2:green_counter"),
            find("forget_puzzle3:green_counter"),
        )
    val yellow_counter =
        listOf(
            find("forget_puzzle1:yellow_counter"),
            find("forget_puzzle2:yellow_counter"),
            find("forget_puzzle3:yellow_counter"),
        )
}

/** Server varp (skilling id 65998, saved): the rowdy dwarf's request (index + 1, 0 = none yet). */
internal object FtVarps : VarpReferences() {
    val rowdy_item = find("forget_rowdy_item")

    /** Server varp (65683): our exact stage while the quest varbit holds Quest Helper's (QH sync). */
    val step = find("forget_step")
}

internal object FtVarpBuilds : VarpBuilder() {
    init {
        build("forget_rowdy_item")
        build("forget_step")
    }
}
