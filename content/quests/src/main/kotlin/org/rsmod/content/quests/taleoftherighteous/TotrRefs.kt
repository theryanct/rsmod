package org.rsmod.content.quests.taleoftherighteous

import org.rsmod.api.type.builders.area.AreaBuilder
import org.rsmod.api.type.builders.map.area.MapAreaBuilder
import org.rsmod.api.type.refs.area.AreaReferences
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.area.polygon.VertexCoord

// Every cache ref Tale of the Righteous uses (rev 243 names: the cache calls it `shayzienquest`).

internal object TotrNpcs : NpcReferences() {
    /* Phileas Rimor: base multinpc on `shayzienquest` (0-14 shows the child; gone from 15). */
    val phileas = find("phileas_rimor")
    val phileas_vis = find("phileas_rimor_visible")

    /* Lord Shiro Shayzien, War Tent 1st floor: base multinpc on `akd` (0-19 shows the child). */
    val shiro = find("shiro_shayzien")
    val shiro_vis = find("shiro_shayzien_vis")

    /* The Library Historical Archive. Istoria's base is a multinpc on `akd` (2op child). */
    val archeio = find("raidquest_library_archive_guardian")
    val pagida = find("raidquest_library_traphunter")
    val istoria = find("raidquest_library_historian")
    val istoria_vis = find("raidquest_library_historian_2op")
    val istoria_3op = find("raidquest_library_historian_3op")

    /* The Tower of Magic prison puzzle and the cave. */
    val device = find("shayzienquest_puzzle_piece")
    val lizardman = find("shayzienquest_lizardman_boss")
    val voice = find("shayzienquest_ghost")

    /* Mount Quidamortem: the summit pair (multinpcs on `shayzienquest`, shown 0-11) and the pair
     * that moves into the cave (shown from 12, `TotrCave`). */
    val temple_duffy = find("raids_temple_duffy")
    val temple_duffy_vis = find("raids_temple_duffy_visible")
    val temple_gnosi = find("raids_temple_gnosi")
    val temple_gnosi_vis = find("raids_temple_gnosi_visible")
    val cave_duffy = find("shayzienquest_duffy")
    val cave_gnosi = find("shayzienquest_gnosi")
}

internal object TotrLocs : LocReferences() {
    /* Tower of Magic prison: the cell gates (west, east), the crystals, the way out. */
    val gate_west = find("shayzienquest_prisondoor_r")
    val gate_east = find("shayzienquest_prisondoor_l")
    val crystal_cyan = find("shayzienquest_crystal_cyan")
    val crystal_magenta = find("shayzienquest_crystal_magenta")
    val crystal_yellow = find("shayzienquest_crystal_yellow")
    val crystal_white = find("shayzienquest_crystal_complete")
    val portal = find("shayzienquest_prison_portal")
    val skeleton = find("shayzienquest_prison_skeleton_main")
    val skeleton_hint = find("shayzienquest_prison_skeleton_hint")

    /* Mount Quidamortem's crevice: children of the `shayzienquest_cave` multiloc (rope from 9). */
    val crevice_norope = find("shayzienquest_cave_norope")
    val crevice_rope = find("shayzienquest_cave_rope")

    /* Quidamortem Cave. */
    val exit_rope = find("shayzienquest_lab_exit")
    val blockage = find("shayzienquest_blockage")
    val boulder = find("shayzienquest_boulder")
    val magic_gate = find("shayzienquest_cave_door")
    val altar = find("shayzienquest_lab_altar")
}

internal object TotrObjs : ObjReferences() {
    val rope = find("rope")
    val coins = find("coins")
    val dusty_note = find("shayzienquest_note")
    val xerician_fabric = find("xeric_fabric")
    val memoir_page = find("veos_memoirs_shay_page")
}

internal object TotrVarBits : VarBitReferences() {
    /** The quest varbit (`shayzienquest_main` bits 0-5; cache db end state 17). */
    val progress = find("shayzienquest")
    /** Set once the History and Hearsay page is in Kharedst's memoirs. */
    val memoir_page = find("shayzien_page")
}

internal object TotrComponents : ComponentReferences() {
    /** Standard spellbook strike/bolt/blast/wave/surge (wind, water, earth, fire). */
    val spells =
        listOf("strike", "bolt", "blast", "wave", "surge").flatMap { tier ->
            listOf("wind", "water", "earth", "fire").map { element -> find("magic_spellbook:${element}_$tier") }
        }
}

internal object TotrSeqs : SeqReferences() {
    val push = find("human_push")
}

internal object TotrAreas : AreaReferences() {
    /** Custom map area (32761): inside Phileas Rimor's house. */
    val phileas_house = find("totr_phileas_house")
}

/** Creates the custom `totr_phileas_house` area type (the map polygon only places it). */
internal object TotrAreaBuilds : AreaBuilder() {
    init {
        build("totr_phileas_house")
    }
}

/** Phileas' house west of the Cloak and Stagger (walls x 1539-1545, z 3567-3573). */
internal object TotrPhileasHouseArea : MapAreaBuilder() {
    override fun onPackMapTask() {
        area(TotrAreas.phileas_house) {
            polygon(levels = 0..0) {
                vertex(VertexCoord(24, 55, 4, 48))
                vertex(VertexCoord(24, 55, 9, 48))
                vertex(VertexCoord(24, 55, 9, 53))
                vertex(VertexCoord(24, 55, 4, 53))
            }
        }
    }
}
