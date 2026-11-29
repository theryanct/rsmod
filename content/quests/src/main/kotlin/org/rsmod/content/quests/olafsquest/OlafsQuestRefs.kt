package org.rsmod.content.quests.olafsquest

import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences

// Every cache ref Olaf's Quest uses (rev 243; re-check after cache updates).

internal object OlafNpcs : NpcReferences() {
    /** Olaf Hradson; the world spawns `olaf_camp` (multinpc on `graveyard`, no ops of its own). */
    val olaf = find("olaf")
    val olaf_camp = find("olaf_camp")
    val ingrid = find("olaf_ingrid")
    /** Volf Olafson as the world spawns him (multinpc on `graveyard`, with its own Talk-to). */
    val volf_multi = find("olaf_volf_multi")
    val ulfric = find("olaf2_ulfric")
    val ulfric_rise = find("olaf2_ulfric_rise")
    val boulder = find("olaf2_cave_boulder")
    val skeletons =
        listOf(
            find("olaf2_undead_viking_lvl40"),
            find("olaf2_undead_viking_lvl40_b"),
            find("olaf2_undead_viking_lvl40_c"),
            find("olaf2_undead_viking_lvl50"),
            find("olaf2_undead_viking_lvl50_b"),
            find("olaf2_undead_viking_lvl50_c"),
            find("olaf2_undead_viking_lvl60"),
            find("olaf2_undead_viking_lvl60_b"),
            find("olaf2_undead_viking_lvl60_c"),
        )
}

internal object OlafLocs : LocReferences() {
    val windswept_tree = find("olaf_windswept_tree")
    val embers = find("olaf_embers")
    /** The fire by Olaf: the map's multiloc (`olaf_fire_multi`: 0 fire, 1 embers) and its base. */
    val fires = listOf(find("olaf_multi_fire"), find("olaf_embers"), find("olaf_fire_base"))
    val picture_wall = find("olaf2_skull_puzzle_wall")
    /** The walkway's gaps (real map: 2722 and 2724, 10168). */
    val walkway_hotspots =
        listOf(find("olaf2_invis_hotspot_barrel1"), find("olaf2_invis_hotspot_barrel2"))
    val gate = find("olaf2_rusty_gate_puzzle")
    val chest = find("olaf2_chest_closed")
    val exits = listOf(find("olaf2_dungeon_exit_right"), find("olaf2_dungeon_exit_left"))
}

internal object OlafObjs : ObjReferences() {
    val logs = find("olaf_windswept_logs")
    val carving_ingrid = find("olaf_woodcarvinga")
    val carving_volf = find("olaf_woodcarvingb")
    val planks = find("olaf_woodplank")
    val map = find("olaf_treasuremap")
    val parchment = find("olaf2_ulfric_note")
    val barrel = find("olaf2_walkway_repair_barrel_inv")
    /** Cross, square, triangle, hexagon, star (OSRS Wiki item ids 11039-11043). */
    val keys = (1..5).map { find("olaf2_gate_key_$it") }
    val rope = find("rope")
    val tinderbox = find("tinderbox")
    val bread = find("bread")
    val shark = find("shark")
    val coins = find("coins")
    val ruby = find("ruby")
}

internal object OlafVarBits : VarBitReferences() {
    val quest = find("olaf_quest_var")
    val ingrid = find("olaf_ingrid_quest")
    val volf = find("olaf_volf_quest")
    val fire = find("olaf_fire_multi")
    val killed_ulfric = find("olaf2_killed_ulfric")
    val treasure = find("olaf2_treasure")
    /** The picture wall's disks: top, left, right, bottom. */
    val disks = (1..4).map { find("olaf2_gate_disk_$it") }
    val puzzle_done = find("olaf2_gate_completed")
    val read_note = find("olaf2_read_note")
    val walkway_1 = find("olaf2_walkway_1")
    val walkway_2 = find("olaf2_walkway_2")
    /** Falls off the walkway (each adds 2.4% to the crossing chance). */
    val falls = find("olaf2_walkway_var")
}

internal object OlafSeqs : SeqReferences() {
    val skull_lever = find("olaf2_skull_lever")
    val fall_off_barrel = find("olaf2_fall_off_barrel")
    val ulfric_rise = find("olaf2_ulfric_rise")
    val boulder_push = find("olaf2_human_boulder_push")
}

internal object OlafInterfaces : InterfaceReferences() {
    val skull_puzzle = find("olaf2_skull_puzzle")
    val lock_gate = find("olaf2_lock_gate")
    val map = find("olaf2_treasuremap")
    val parchment = find("olaf2_ulric_parchment")
}

internal object OlafComponents : ComponentReferences() {
    /* The picture wall (cache ops "Pull" / "Confirm" on the lever models). */
    val lever_top = find("olaf2_skull_puzzle:olaf2_lever_top")
    val lever_left = find("olaf2_skull_puzzle:olaf2_lever_left")
    val lever_bottom = find("olaf2_skull_puzzle:olaf2_lever_bottom")
    val lever_right = find("olaf2_skull_puzzle:olaf2_lever_right")
    val lever_confirm = find("olaf2_skull_puzzle:olaf2_lever_confirm")
    val levers = listOf(lever_top, lever_left, lever_bottom, lever_right, lever_confirm)
    /** The skull's four disks: top, left, right, bottom. */
    val disks =
        listOf(
            find("olaf2_skull_puzzle:olaf2_skull_top"),
            find("olaf2_skull_puzzle:olaf2_skull_left"),
            find("olaf2_skull_puzzle:olaf2_skull_right"),
            find("olaf2_skull_puzzle:olaf2_skull_bottom"),
        )

    /* The gate's lock (cache op "Open" on the five lock models). */
    val square_lock = find("olaf2_lock_gate:olaf2_square_lock_button")
    val cross_lock = find("olaf2_lock_gate:olaf2_cross_lock_button")
    val triangle_lock = find("olaf2_lock_gate:olaf2_triangle_lock_button")
    val circle_lock = find("olaf2_lock_gate:olaf2_circle_lock_button")
    val star_lock = find("olaf2_lock_gate:olaf2_star_lock_button")
    val key_slot = find("olaf2_lock_gate:olaf_key_dummy")

    val parchment_text = find("olaf2_ulric_parchment:olaf2_parchment_text")
}
