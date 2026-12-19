package org.rsmod.content.quests.betweenarock

import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences

// Every cache ref Between a Rock... and the Keldagrim mine travel use (re-check after cache updates).

internal object RockNpcs : NpcReferences() {
    /** Children of `dwarfrock_multi_dondakan` (0-100 with his pickaxe, 110 without). */
    val dondakans = listOf(find("dwarfrock_dondakan"), find("dwarfrock_dondakan_noaxe"))
    val engineer = find("dwarfrock_engineer1")
    val khorvak = find("dwarfrock_engineer2")
    val rolad = find("dwarfrock_rolad")
    val librarian = find("dwarf_city_librarian")
    val scorpion = find("scorpion")
    val being = find("dwarf_rock_actual_demon")
    val ferryman_entrance = find("dwarfrock_ferryman1")
    val ferryman_mines = find("dwarfrock_ferryman2")
    /** The docks boatman: multi on `giantdwarf_quest` (0 pre-quest child, else post-quest). */
    val boatman_mines = find("dwarf_city_boatman_mines")
    val boatman_entrance = find("dwarf_city_boatman_mines_postquest")
    val boatman_city = find("dwarf_city_boatman_city")

    /** Arzinian avatars: [form][tier], tier 0 invincible (blue), 1 level 125, 2 level 75. */
    val avatarMage =
        listOf(find("dwarf_rock_avatar_mage"), find("dwarf_rock_avatar_mage_green"), find("dwarf_rock_avatar_mage_yellow"))
    val avatarArcher =
        listOf(
            find("dwarf_rock_avatar_archer"),
            find("dwarf_rock_avatar_archer_green"),
            find("dwarf_rock_avatar_archer_yellow"),
        )
    val avatarWarrior =
        listOf(
            find("dwarf_rock_avatar_warrior"),
            find("dwarf_rock_avatar_warrior_green"),
            find("dwarf_rock_avatar_warrior_yellow"),
        )
    val avatars = avatarMage + avatarArcher + avatarWarrior
}

internal object RockLocs : LocReferences() {
    val book_cart = find("dwarfrock_book_cart")
    val cannon = find("dwarf_rock_multicannon1")
    val firewalls =
        listOf(
            find("dwarf_firewall_straight"),
            find("dwarf_firewall_diagonal"),
            find("dwarf_firewall_centre_straight"),
            find("dwarf_firewall_centre_diagonal"),
        )
    val centre_flames = listOf(find("dwarf_firewall_centre_straight"), find("dwarf_firewall_centre_diagonal"))

    /* Keldagrim entrance travel. */
    val rellekka_tunnel = find("trollromance_stronghold_exit_tunnel")
    val cave_tunnel = find("trollromance_piste_exit_tunnel_bottom")
    val statue_crack = find("dwarf_cavewall_tunnel")
    val mines_cave_entrance = find("dwarf_cave_entrance")
}

internal object RockObjs : ObjReferences() {
    val book = find("dwarf_rock_book")
    val page1 = find("dwarf_rock_page1")
    val page2 = find("dwarf_rock_page2")
    val page3 = find("dwarf_rock_page3")
    val pages2 = find("dwarf_rock_pagex2")
    val pages3 = find("dwarf_rock_pagex3")
    val base_schematic = find("dwarf_rock_base_schematic")
    val schematic_dondakan = find("dwarf_rock_schematic1")
    val schematic_engineer = find("dwarf_rock_schematic2")
    val schematic_khorvak = find("dwarf_rock_schematic3")
    val schematic_assembled = find("dwarf_rock_schematic_assembled")
    val gold_cannonball = find("dwarf_rock_cannonball_gold")
    val helmet = find("dwarf_goldrock_helmet")
    val gold_ore = find("gold_ore")
    val gold_bar = find("gold_bar")
    val perfect_gold_bar = find("perfect_gold_bar")
    val perfect_gold_ore = find("perfect_gold_ore")
    val ammo_mould = find("ammo_mould")
    val double_ammo_mould = find("double_ammo_mould")
    val hammer = find("hammer")
    val dwarven_stout = find("dwarven_stout")
    val rune_pickaxe = find("rune_pickaxe")
    val coins = find("coins")
    val ring_of_charos_a = find("ring_of_charos_unlocked")
    val granite_boots = find("granite_boots")

    /** Other metals Dondakan has already tried ("Tried that, didn't work."). */
    val tried =
        listOf(
            find("bronze_bar"),
            find("iron_bar"),
            find("steel_bar"),
            find("mithril_bar"),
            find("adamantite_bar"),
            find("runite_bar"),
            find("silver_bar"),
            find("copper_ore"),
            find("tin_ore"),
            find("iron_ore"),
            find("mithril_ore"),
            find("adamantite_ore"),
            find("runite_ore"),
            find("silver_ore"),
            find("coal"),
        )
    val schematics = listOf(base_schematic, schematic_dondakan, schematic_engineer, schematic_khorvak)
}

internal object RockVarBits : VarBitReferences() {
    val quest = find("dwarfrock_quest")
    val schematics_solved = find("dwarfrock_schematics_solved")
    val rolad_schematics_heardof = find("dwarfrock_rolad_schematics_heardof")
    val inside_visited = find("dwarfrock_inside_visited")
    val inside_timeleft = find("dwarfrock_inside_timeleft")
    /** Dondakan has seen gold (Quest Helper's hasUsedGoldBar): next is the golden cannonball. */
    val gold_cannonball = find("dwarfrock_gold_cannonball")
    val fired_gold_cannonball = find("dwarfrock_fired_gold_cannonball")
    val met_engineer = find("dwarfrock_met_engineer")
}

internal object RockVarps : VarpReferences() {
    /**
     * Server varp (65963): bits 0-2 book pages 1-3 found, 3 book read, 4 base schematic torn out, 5
     * engineer's schematic given, 6 Khorvak's schematic given, 7 avatar defeated, 8 inside the rock.
     */
    val progress = find("bar_progress")
}

internal object RockTimers : TimerReferences() {
    /** Custom timer (65610): the golden helmet / inside-the-rock check, every tick. */
    val inside = find("bar_inside")
}

internal object RockVarpBuilds : VarpBuilder() {
    init {
        build("bar_progress")
    }
}
