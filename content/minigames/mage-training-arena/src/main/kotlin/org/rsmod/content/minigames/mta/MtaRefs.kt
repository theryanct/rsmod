package org.rsmod.content.minigames.mta

import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences

internal object MtaNpcs : NpcReferences() {
    val entrance_guardian = find("magictraining_guard_entrance")
    val rewards_guardian = find("magictraining_guard_rewards")
    /** Only used for the progress hat's chathead. */
    val pizazz_hat = find("magictraining_pizazz_hat")
}

internal object MtaLocs : LocReferences() {
    /** The arena's front "Doorway" (3363,3299): Enter from either side. */
    val doorway = find("magictraining_temple_door")
    val tele_portal = find("magictraining_teledoor")
    val alchem_portal = find("magictraining_alchemdoor")
    val encha_portal = find("magictraining_enchantdoor")
    val grave_portal = find("magictraining_gravedoor")
    /** "Exit Teleport": one per room (and one per Telekinetic Theatre maze). */
    val exit_portal = find("magictraining_returndoor")
}

internal object MtaObjs : ObjReferences() {
    val hat_dull = find("magictraining_proghat_dull")
    val hat_energised = find("magictraining_proghat_energised")
    val hat_full = find("magictraining_proghat_full")
    val arena_book = find("magictraining_arenalorebook")
    val coins = find("coins")
    /** Any of these counts as owning a rune pouch (the shop sells one only if none is owned). */
    val rune_pouches =
        listOf(
            find("bh_rune_pouch"),
            find("bh_rune_pouch_trouver"),
            find("divine_rune_pouch"),
            find("divine_rune_pouch_trouver"),
        )
}

internal object MtaInterfaces : InterfaceReferences() {
    /** Lobby points HUD; the four counters are plain text the server sets (no var hooks). */
    val hud = find("magictraining_main")
    /** Rewards shop; its cs2 (3253..3262) reads the cost enums 2755-2758 and varps if1..if4. */
    val shop = find("magictraining_shop")
}

internal object MtaComponents : ComponentReferences() {
    val hud_tele = find("magictraining_main:magictrain_tele_points")
    val hud_alch = find("magictraining_main:magictrain_alch_points")
    val hud_ench = find("magictraining_main:magictrain_ench_points")
    val hud_grave = find("magictraining_main:magictrain_grave_points")

    /** Reward list; children 0..24 are enum 2753's slots (ops Select / Examine). */
    val shop_content = find("magictraining_shop:content")
    val shop_make1 = find("magictraining_shop:make1")
    val shop_make5 = find("magictraining_shop:make5")
    val shop_make10 = find("magictraining_shop:make10")
    val shop_makeall = find("magictraining_shop:makeall")
    val shop_buyx = find("magictraining_shop:buyx")
    val shop_confirm = find("magictraining_shop:confirm")
}

/**
 * The four pizazz point totals. No named cache var holds them; these are the unnamed cache varbits
 * 1485/1486 (varp 624) and 1488/1489 (varp 625), named in varbit.sym by this branch. They sit
 * right before the named magictraining varbits (1498+) and their widths (13/14/15/13 bits) fit
 * the caps in HUD order (8000/16000/32000/8000). The client never reads them.
 */
internal object MtaVarbits : VarBitReferences() {
    val points_tele = find("magictraining_points_tele")
    val points_alchem = find("magictraining_points_alchem")
    val points_encha = find("magictraining_points_encha")
    val points_grave = find("magictraining_points_grave")
    /** 1 once the Entrance Guardian has handed out the first progress hat. */
    val met_guardian = find("magictraining_entra_noob")
    val bones_to_peaches = find("magictraining_bonespeaches")
    /** Selected shop slot (enum 2753 key, 63 = none); on varp smithbars, transmitted. */
    val shop_selected = find("magictraining_shop")
}

internal object MtaVarps : VarpReferences() {
    /** Temporary interface varps the shop cs2 reads: Telekinetic, Alchemist, Enchantment, Graveyard. */
    val if1 = find("if1")
    val if2 = find("if2")
    val if3 = find("if3")
    val if4 = find("if4")
    /** Shop quantity (cs2 shows "x N"). */
    val quantity = find("makexcrafting")
}

internal object MtaNpcSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<MtaNpcSpawns>("npcs.toml")
    }
}

// Authored: Alchemists' Playground refs (branch 2).
internal object MtaAlchemyNpcs : NpcReferences() {
    /** The Alchemy Guardian (2x2, spawned in the middle of the hall). */
    val guardian = find("magictraining_guard_alchem")
}

internal object MtaAlchemyLocs : LocReferences() {
    /**
     * The six cupboards in clockwise order (closed and open look; the map places the open ones):
     * 0..2 on the west wall at z 9632/9636/9640, 3..5 on the east wall at z 9640/9636/9632.
     */
    val cupboards =
        listOf(
            listOf(find("magictraining_alchem_cupboard0"), find("magictraining_alchem_cupboard0_open")),
            listOf(find("magictraining_alchem_cupboard1"), find("magictraining_alchem_cupboard1_open")),
            listOf(find("magictraining_alchem_cupboard2"), find("magictraining_alchem_cupboard2_open")),
            listOf(find("magictraining_alchem_cupboard3"), find("magictraining_alchem_cupboard3_open")),
            listOf(find("magictraining_alchem_cupboard4"), find("magictraining_alchem_cupboard4_open")),
            listOf(find("magictraining_alchem_cupboard5"), find("magictraining_alchem_cupboard5_open")),
        )
    /** "Coin Collector" (3364,9646,2): Deposit. */
    val coin_collector = find("magictraining_coin_collector")
}

internal object MtaAlchemyObjs : ObjReferences() {
    val leather_boots = find("magictraining_leather_boots")
    val adamant_kiteshield = find("magictraining_adamant_kiteshield")
    val adamant_med_helm = find("magictraining_adamant_med_helm")
    val emerald = find("magictraining_emerald")
    val rune_longsword = find("magictraining_rune_longsword")
    /** The room's own (untradeable) coins that alchemy pays out. */
    val coins = find("magictraining_coins")
    /** Thieving coin pouches: not allowed into the room (the Wiki). */
    val coin_pouches =
        listOf(
            find("pickpocket_coin_pouch_citizen"),
            find("pickpocket_coin_pouch_farmer"),
            find("pickpocket_coin_pouch_ham"),
            find("pickpocket_coin_pouch_warrior"),
            find("pickpocket_coin_pouch_rogue"),
            find("pickpocket_coin_pouch_cavegoblin"),
            find("pickpocket_coin_pouch_guard"),
            find("pickpocket_coin_pouch_fremennik"),
            find("pickpocket_coin_pouch_bandit2"),
            find("pickpocket_coin_pouch_desertbandit"),
            find("pickpocket_coin_pouch_knight"),
            find("pickpocket_coin_pouch_bandit"),
            find("pickpocket_coin_pouch_watchman"),
            find("pickpocket_coin_pouch_menaphite"),
            find("pickpocket_coin_pouch_paladin"),
            find("pickpocket_coin_pouch_gnome"),
            find("pickpocket_coin_pouch_hero"),
            find("pickpocket_coin_pouch_elf"),
            find("pickpocket_coin_pouch_vyre"),
            find("pickpocket_coin_pouch_varlamore_wealthy"),
            find("pickpocket_coin_pouch_pirate"),
        )
}

internal object MtaAlchemyInterfaces : InterfaceReferences() {
    /** The values table overlay (labels are cache text; the server sets costs, arrows, points). */
    val table = find("magictraining_alchem")
}

internal object MtaAlchemyComponents : ComponentReferences() {
    /** Text "999" per row: boots, kiteshield, med helm, emerald, longsword (cache label order). */
    val costs =
        listOf(
            find("magictraining_alchem:magictrain_alchem_cost1"),
            find("magictraining_alchem:magictrain_alchem_cost2"),
            find("magictraining_alchem:magictrain_alchem_cost3"),
            find("magictraining_alchem:magictrain_alchem_cost4"),
            find("magictraining_alchem:magictrain_alchem_cost5"),
        )
    /** The green "free to convert" arrow per row. */
    val arrows =
        listOf(
            find("magictraining_alchem:magictrain_arrow1"),
            find("magictraining_alchem:magictrain_arrow2"),
            find("magictraining_alchem:magictrain_arrow3"),
            find("magictraining_alchem:magictrain_arrow4"),
            find("magictraining_alchem:magictrain_arrow5"),
        )
    /** "Pizazz Points:" value. */
    val points = find("magictraining_alchem:magictrain_alchem_pts")
}

internal object MtaAlchemyVarbits : VarBitReferences() {
    /** Coin reward still owed when the bank and inventory were full (paid with the next deposit). */
    val coinreward = find("magictraining_alchem_coinreward")
}

// Authored: Enchanting Chamber refs (branch 3).
internal object MtaEnchantNpcs : NpcReferences() {
    /** The Enchantment Guardian (Wiki pin 3364,9647,0). */
    val guardian = find("magictraining_guard_encha")
}

internal object MtaEnchantLocs : LocReferences() {
    /** Take-from piles; the map places several of each (one of each kind in every corner). */
    val cube_pile = find("magictraining_enchan_shapepile1")
    val cylinder_pile = find("magictraining_enchan_shapepile2")
    val icosahedron_pile = find("magictraining_enchan_shapepile3")
    val pentamid_pile = find("magictraining_enchan_shapepile4")
    /** The "Hole" in the middle of the room (3363,9640,0): Deposit. */
    val hole = find("magictraining_encha_hole")
}

internal object MtaEnchantObjs : ObjReferences() {
    val cube = find("magictraining_enchan_cube")
    val cylinder = find("magictraining_enchan_cylinder")
    /** Spelled "icosahendron" in the cache (the item itself was renamed in 2006). */
    val icosahedron = find("magictraining_enchan_icosahendron")
    val pentamid = find("magictraining_enchan_pentamid")
    val orb = find("magictraining_enchan_shapeorb")
    /** The room's own dragonstone (world-spawns places six; piles give one 1/32 of the time). */
    val dragonstone = find("magictraining_dragonstone")
    /** The orb reward runes (own refs: BaseObjs.death_rune points at chaosrune). */
    val death_rune = find("deathrune")
    val cosmic_rune = find("cosmicrune")
    val blood_rune = find("bloodrune")
}

internal object MtaEnchantInterfaces : InterfaceReferences() {
    /** The bottom-right overlay: Pizazz points and the current bonus shape. */
    val hud = find("magictraining_encha")
}

internal object MtaEnchantComponents : ComponentReferences() {
    /** "Pizazz Points:" value. */
    val points = find("magictraining_encha:magictrain_encha_pts")
    /** One layer per shape (the shape model inside); only the bonus shape's is shown. */
    val lay_cube = find("magictraining_encha:magictrain_encha_laycube")
    val lay_cylinder = find("magictraining_encha:magictrain_encha_laycyl")
    val lay_icosahedron = find("magictraining_encha:magictrain_encha_layico")
    val lay_pentamid = find("magictraining_encha:magictrain_encha_laypent")
}

internal object MtaEnchantVarbits : VarBitReferences() {
    /** Orbs deposited and not yet paid out in runes (12 bits; the Wiki's 4,000-orb cap). */
    val orbtotal = find("magictraining_enchan_orbtotal")
    /** Shapes enchanted since the last "tenth shape" double (4 bits, 0..9). */
    val convcount = find("magictraining_ench_convcount")
}

// Authored: Creature Graveyard refs (branch 4).
internal object MtaGraveyardNpcs : NpcReferences() {
    val guardian = find("magictraining_guard_grave")
}

internal object MtaGraveyardLocs : LocReferences() {
    /** "Bones" piles (Grab); the map places them. Index 0..3 is the pile's own bone cycle. */
    val piles =
        listOf(
            find("magictraining_bones_pile1"),
            find("magictraining_bones_pile2"),
            find("magictraining_bones_pile3"),
            find("magictraining_bones_pile4"),
        )
    /** "Food chute" (Deposit): eight in the walls (Wiki map pins). */
    val chute = find("magictraining_grave_foodshute")
}

internal object MtaGraveyardObjs : ObjReferences() {
    /** The four "Animals' bones" types, worth 1, 2, 3 and 4 fruit each (the Wiki). */
    val bones =
        listOf(
            find("magictraining_bones1"),
            find("magictraining_bones2"),
            find("magictraining_bones3"),
            find("magictraining_bones4"),
        )
    val banana = find("banana")
    val peach = find("peach")
    /** Plain bones: not allowed into the room since the 2024 change (they'd make fruit too). */
    val plain_bones = find("bones")
    /** The exit rune rewards (one per point). */
    val water_rune = find("waterrune")
    val earth_rune = find("earthrune")
    val nature_rune = find("naturerune")
    val death_rune = find("deathrune")
    val blood_rune = find("bloodrune")
}

internal object MtaGraveyardSpots : SpotanimReferences() {
    /** The falling bones (one look per bone type). */
    val drops =
        listOf(
            find("magictraining_bone_drop1"),
            find("magictraining_bone_drop2"),
            find("magictraining_bone_drop3"),
            find("magictraining_bone_drop4"),
        )
}

internal object MtaGraveyardInterfaces : InterfaceReferences() {
    /** The bottom-right overlay: Pizazz points and the bone key (cache text/models). */
    val hud = find("magictraining_grave")
}

internal object MtaGraveyardComponents : ComponentReferences() {
    /** "Pizazz Points:" value. */
    val points = find("magictraining_grave:magictrain_grave_pts")
}

/**
 * Exit runes still owed (one per point scored since the last exit). No cache var is meant for
 * this; it reuses the room's own cache varbits magictraining_grave_bone1count (low 6 bits) and
 * magictraining_grave_bone2count (high 6 bits), so up to 4,095 runes survive a logout inside.
 */
internal object MtaGraveyardVarbits : VarBitReferences() {
    val owed_low = find("magictraining_grave_bone1count")
    val owed_high = find("magictraining_grave_bone2count")
}

// Authored: Telekinetic Theatre refs (branch 5).
internal object MtaTeleNpcs : NpcReferences() {
    /** The Telekinetic Guardian (one per maze room, Wiki map pins). */
    val guardian = find("magictraining_guard_tele")
    /** The Maze Guardian statue: Observe (op1), Reset (op3); the Telekinetic Grab target. */
    val statue = find("magictraining_guard_maze_incomplete")
    /** The statue while it slides (no ops, so it can't be grabbed again mid-move). */
    val moving = find("magictraining_guard_maze_moving")
    /** The freed guardian on the solved maze's pad: New-maze (op1). */
    val freed = find("magictraining_guard_maze_complete")
}

internal object MtaTeleObjs : ObjReferences() {
    /** The five-maze bonus pays 10 law runes. */
    val law_rune = find("lawrune")
}

internal object MtaTeleInterfaces : InterfaceReferences() {
    /** The bottom-right overlay ("Telekinetic", "Pizazz Points:", "Solved:"). */
    val hud = find("magictraining_tele")
}

internal object MtaTeleComponents : ComponentReferences() {
    /** "Pizazz Points:" value. */
    val points = find("magictraining_tele:magictrain_tele_pts")
    /** "Solved:" value (mazes solved towards the five-maze bonus). */
    val solved = find("magictraining_tele:magictrain_maze_number")
}

/**
 * The room's cache varbits (all on the Perm varps magictraining5/6, so they survive a logout).
 * - [streak]: mazes solved towards the five-maze bonus (0..4). The cache's
 *   magictraining_tele_points_old (13 bits) is otherwise unused since points moved to
 *   [MtaVarbits.points_tele]; this branch reuses it as the streak counter.
 * - [solved]: 1 while the current maze is solved and not yet swapped for a new one (no double
 *   credit; a relog on a solved maze gets the freed guardian back).
 * - [camstat]: 1 while the Observe view is on.
 */
internal object MtaTeleVarbits : VarBitReferences() {
    val streak = find("magictraining_tele_points_old")
    val solved = find("magictraining_mazesolved")
    val camstat = find("magictraining_tele_camstat")
}
