package org.rsmod.content.quests.ascentofarceuus

import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences

// Every cache ref The Ascent of Arceuus uses.

internal object AoaNpcs : NpcReferences() {
    /* Mori: by Thana's body (multinpc on arcquest 0-5) and in the church after the quest (14). */
    val mori = find("arcquest_mori")
    val mori_vis = find("arcquest_mori_visible")
    val mori_post = find("arcquest_mori_postquest")
    val mori_post_vis = find("arcquest_mori_postquest_visible")

    /* Councillor Andrews, Kourend Castle 1st floor (multinpc on akd). */
    val andrews = find("zeah_head_councillor")
    val andrews_vis = find("zeah_head_councillor_vis")

    /* Tower Mages: the world-spawned guard outside the doors, the quest's second guard and the
     * three inside. */
    val tower_guard = find("arceuus_towerguardian")
    val tower_mage1 = find("arcquest_towermage1")
    val tower_mage2 = find("arcquest_towermage2")
    val tower_mage3 = find("arcquest_towermage3")
    val tower_mage4 = find("arcquest_towermage4")
    val tower_mage5 = find("arcquest_towermage5")
    val inside_mages = listOf(tower_mage2, tower_mage3, tower_mage4, tower_mage5)

    val tormented_soul1 = find("arcquest_ghost1")
    val tormented_soul2 = find("arcquest_ghost2")
    val trapped_soul = find("arcquest_soul")

    /* Asteros (multinpc on akd) and Lord Trobin: in a trance (arcquest 0-12), then himself
     * (trobin_arceuus_tower_vis 1). */
    val asteros = find("asteros_arceuus")
    val asteros_vis = find("asteros_arceuus_vis")
    val trobin_focus = find("trobin_arceuus_focus")
    val trobin_focus_vis = find("trobin_arceuus_focus_visible")
    val trobin = find("trobin_arceuus")
    val trobin_vis = find("trobin_arceuus_visible")

    /* The Tasakaal, Karuulm Slayer Dungeon (world spawns). */
    val kaal_ket = find("tasakaal_ket")
    val kaal_mej = find("tasakaal_mej")
    val kaal_xil = find("tasakaal_xil")
}

internal object AoaLocs : LocReferences() {
    val door_left = find("arcquest_tower_door_left")
    val door_right = find("arcquest_tower_door_right")
    val stairs_lower_left = find("arcquest_stairs_lower_left")
    val stairs_lower_right = find("arcquest_stairs_lower_right")
    val stairs_upper_left = find("arcquest_stairs_upper_left")
    val stairs_upper_right = find("arcquest_stairs_upper_right")

    /* The tracking trail: the multiloc variants that carry Inspect (arcquest 8-10 / 9 / 9-10). */
    val grave = find("arcquest_grave_op")
    val stump = find("arcquest_hunting_tree_stump_op")
    val bush = find("arcquest_hunting_bush_op")
    val plant = find("arcquest_hunting_plant_op")
    val plant2 = find("arcquest_hunting_plant2_op")
    val trail_end = find("arcquest_hunting_end_op")

    /* The rocks around the Dark Altar (Inspect at arcquest 12). */
    val rocks1 = find("arcquest_rocks_1_op")
    val rocks2 = find("arcquest_rocks_2_op")
}

internal object AoaObjs : ObjReferences() {
    val coins = find("coins")

    /** A Dark Disposition, the Kharedst's memoirs page. */
    val dark_disposition = find("veos_memoirs_arc_page")
}

internal object AoaVarBits : VarBitReferences() {
    val quest = find("arcquest")
    val trail1 = find("arcquest_hunting_trail_1")
    val trail2 = find("arcquest_hunting_trail_2")
    val trail3 = find("arcquest_hunting_trail_3")
    val trail4 = find("arcquest_hunting_trail_4")
    val trail5 = find("arcquest_hunting_trail_5")
    val trail6 = find("arcquest_hunting_trail_6")
    val device_location = find("arcquest_device_location")
    val trobin_vis = find("trobin_arceuus_tower_vis")

    /** A Dark Disposition added to Kharedst's memoirs. */
    val memoir_page = find("arceuus_page")

    val trails = listOf(trail1, trail2, trail3, trail4, trail5, trail6)
}
