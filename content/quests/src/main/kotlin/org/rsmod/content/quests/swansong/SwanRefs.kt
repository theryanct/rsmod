package org.rsmod.content.quests.swansong

import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.map.CoordGrid

/**
 * Swan Song stages, in the cache quest varbit `swansong` (db end state 200). The values follow the
 * cache's own multinpc tables on that varbit: Herman waits outside the colony up to 20 and the
 * Wise Old Man from 30 to 55 (`swan_multioutside`); the Wise Old Man leaves Draynor from 30 and
 * is back there from 190 (`wom_multi`); he stands in Herman's office at 65-150 and 180
 * (`swan_wom_office`), so he is away while you look for the necromancer (100) and in the final
 * battle (160). The odd jobs live in the cache sub-varbits ([SwanVarBits]).
 */
internal object SwanStage {
    /** Herman: fetch the Wise Old Man from Draynor Village. */
    const val STARTED = 10
    /** The Wise Old Man wants 5 blood, 10 lava and 10 mist runes. */
    const val RUNES = 20
    /** Runes handed over: he waits outside the colony. */
    const val AT_COLONY = 30
    /** "I'm ready to fight.": the tunnel leads into the sea troll ambush. */
    // Quest Helper's values (QH sync; unstarted for Ryan, no migration): 50 kill the trolls, 55-65
    // Herman in the building, 70 the colony jobs, 90/95 Frumscone, 170 kill the queen.
    const val READY = 50
    /** The eight sea trolls are dead: the colony gate opens. */
    const val TROLLS_DEAD = 55
    /** Inside the colony: tell Herman the Wise Old Man is here. */
    const val INSIDE = 60
    /** Help Franklin (the wall) and Arnold (the food stores). */
    const val JOBS = 70
    /** Both jobs done: back to Herman (QH 80 "talk to Herman after tasks"). */
    const val TASKS_DONE = 80
    /** Ask Wizard Frumscone in Yanille for an army. */
    const val ARMY = 90
    /** Walked away from Frumscone's necromancer idea. */
    const val DECLINED = 95
    /** Go and see Malignius Mortifer south of Falador. */
    const val NECROMANCER = 100
    /** Malignius wants 7 bones. */
    const val BONES = 110
    /** Ask the master crafters how to carry bone seeds. */
    const val CRAFTERS = 120
    /** Bring Malignius a pot with a lid. */
    const val POT = 130
    /** Bone seeds in hand: back to Herman for the final battle. */
    const val SEEDS = 140
    /** Herman told about the bone seeds, not yet "I'm ready" (QH 150 "talk to Herman for the final fight"). */
    const val FINAL_TALK = 150
    /** The final battle: the Sea Troll Queen. */
    const val QUEEN = 170
    /** The queen is dead: Herman's reward. */
    const val QUEEN_DEAD = 180
    const val COMPLETE = 200
}

/** Values of the cache sub-varbits (ours; the cache only gives the bit ranges). */
internal object SwanSub {
    /** `swansong_franklin` (drives the press/firebox multilocs: 2 logs, 3-4 lit). */
    const val FRANKLIN_ASKED = 1
    const val FRANKLIN_LOGS = 2
    const val FRANKLIN_LIT = 3
    const val FRANKLIN_DONE = 4

    /** `swansong_arnold` (0-5 show the quest fishing spot `swan_fish`; done hides it). */
    const val ARNOLD_ASKED = 1
    const val ARNOLD_DONE = 6

    const val MONKFISH = 5
    const val AMBUSH_TROLLS = 8
    const val FISHING_TROLLS = 3
    const val BONES = 7
}

internal object SwanCoords {
    /** The quest's start coord (dbrow `startcoord`), outside the colony by the tunnel. */
    val OUTSIDE = CoordGrid(2345, 3650, 0)
    /** The tunnel's two holes: south (outside) and north (towards the gate). */
    val HOLE_SOUTH = CoordGrid(2344, 3651, 0)
    val HOLE_NORTH = CoordGrid(2344, 3654, 0)
    val SOUTH_OF_HOLE = CoordGrid(2344, 3649, 0)
    val NORTH_OF_HOLE = CoordGrid(2344, 3656, 0)
    /** The colony gate (double gate, north edge) and the tiles either side. */
    val GATE_INSIDE = CoordGrid(2343, 3664, 0)
    /** Where the eight ambush trolls come from (between the tunnel and the gate). */
    val AMBUSH =
        listOf(
            CoordGrid(2340, 3657, 0),
            CoordGrid(2342, 3659, 0),
            CoordGrid(2346, 3659, 0),
            CoordGrid(2348, 3657, 0),
            CoordGrid(2339, 3659, 0),
            CoordGrid(2349, 3659, 0),
            CoordGrid(2341, 3660, 0),
            CoordGrid(2347, 3660, 0),
        )
    val WOM_AMBUSH = CoordGrid(2345, 3656, 0)
    /** Outside Herman's office, where Malignius' spell drops you. */
    val OFFICE_DOOR = CoordGrid(2349, 3679, 0)
    /** The final battle on the north shore: the queen (size 5) and the tile in front of her. */
    val QUEEN = CoordGrid(2341, 3701, 0)
    val FRONT_OF_QUEEN = CoordGrid(2343, 3699, 0)
    /** The western wall's five broken sections, in `swansong_wall_1..5` order (cache map). */
    val WALLS =
        listOf(
            CoordGrid(2311, 3682, 0),
            CoordGrid(2311, 3681, 0),
            CoordGrid(2311, 3683, 0),
            CoordGrid(2311, 3685, 0),
            CoordGrid(2311, 3684, 0),
        )
}

internal object SwanNpcs : NpcReferences() {
    /** Herman outside the colony (op-less base: Herman up to 20, the Wise Old Man 30-55). */
    val outside = find("swan_multioutside")
    val herman = find("swan_herman")
    /** The Wise Old Man in Herman's office (op-less base, shown 65-180). */
    val wom_office = find("swan_wom_office")
    /** The Wise Old Man's visible form at the colony (outside and in the office). */
    val wom_colony = find("wom_cutscene_2")
    /** The Draynor Wise Old Man: `wom_multi` (op-less base) shows `wise_old_man`. */
    val wom_multi = find("wom_multi")
    val wise_old_man = find("wise_old_man")
    val wom_ambush = find("swan_wom_ambush")
    val franklin = find("swan_franklin")
    val arnold = find("swan_arnold")
    val devin = find("swan_colonist_1")
    val boat_colonist = find("swan_boat_colonist")
    val george = find("swan_colonist_2")
    val ramara = find("swan_colonist_3")
    val drunken_dwarf = find("swan_drunkendwarf")
    val ogre_shaman = find("ogre_shaman")
    val troll_ambush = find("swan_troll_ambush")
    val troll_fishing_1 = find("swan_troll_fishing_1")
    val troll_fishing_2 = find("swan_troll_fishing_2")
    val troll_fishing_3 = find("swan_troll_fishing_3")
    val queen = find("swan_seatroll_queen")
    val fishing_spot = find("swan_fishingspot")
    val frumscone = find("wizard_frumscone")
    val malignius = find("elemental_wizard_boss")
    /** The mid-age (capeless) and youngest Master Crafters; the eldest sells the cape. */
    val crafter_mid = find("master_crafter_2")
    val crafter_young = find("master_crafter_3")
    val crafter = find("master_crafter")
}

internal object SwanObjs : ObjReferences() {
    val blood = find("bloodrune")
    val lava = find("lavarune")
    val mist = find("mistrune")
    val coins = find("coins")
    val tinderbox = find("tinderbox")
    val hammer = find("hammer")
    val imcando_hammer = find("imcando_hammer")
    val net = find("net")
    val iron_bar = find("iron_bar")
    val iron_sheet = find("iron_sheet")
    val pickaxe = find("bronze_pickaxe")
    val axe = find("bronze_axe")
    val raw_fresh = find("swan_raw_monkfish")
    val fresh = find("swan_monkfish")
    val raw_monkfish = find("raw_monkfish")
    val monkfish = find("monkfish")
    val cabbage = find("cabbage")
    val book = find("swan_book")
    val bones = find("bones")
    val pot = find("pot_empty")
    val pot_lid = find("potlid")
    val airtight_pot = find("favour_airtight_pot")
    val bone_seeds = find("swan_army")
    val brown_apron = find("brown_apron")
    val saradomin_cape = find("saradomin_cape")
    /** Any logs go in the firebox (Wiki: "1 set of logs of any kind"). */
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
            find("redwood_logs"),
            find("achey_tree_logs"),
        )
    /** Fish Arnold calls the wrong type (OSRS: "That not monkfish!"). */
    val other_fish =
        listOf(
            find("raw_monkfish"),
            find("monkfish"),
            find("raw_shrimp"),
            find("shrimp"),
            find("raw_tuna"),
            find("tuna"),
            find("raw_swordfish"),
            find("swordfish"),
            find("raw_lobster"),
            find("lobster"),
        )
}

internal object SwanLocs : LocReferences() {
    val hole = find("swan_hole")
    val gate_l = find("swan_door_l")
    val gate_r = find("swan_door_r")
    val fishing_spot = find("swan_fishingspot")
    val pickaxe = find("swansong_pickaxe")
    val hatchet = find("swansong_hatchet")
    val press = find("swan_machine_crusher")
    val press_cold = find("swan_machine_crusher_inactive")
    val firebox = find("swan_machine_firebox")
    val firebox_logs = find("swan_machine_firebox_logs")
    val firebox_lit = find("swan_machine_firebox_lit")
    val broken_walls =
        listOf(find("swan_broken_wall_1"), find("swan_broken_wall_2"), find("swan_broken_wall_3"))
    val fixed_walls =
        listOf(find("swan_fixed_wall_1"), find("swan_fixed_wall_2"), find("swan_fixed_wall_3"))
    val desk = find("swan_desk")
}

internal object SwanVarBits : VarBitReferences() {
    val quest = find("swansong")
    val franklin = find("swansong_franklin")
    val walls =
        listOf(
            find("swansong_wall_1"),
            find("swansong_wall_2"),
            find("swansong_wall_3"),
            find("swansong_wall_4"),
            find("swansong_wall_5"),
        )
    val arnold = find("swansong_arnold")
    /** Cooked fresh monkfish handed to Arnold (0-5). */
    val fish = find("swansong_fish")
    /** Fishing trolls killed (0-3). */
    val trolls = find("swansong_trolls")
    /** Bones handed to Malignius (0-7). */
    val bones = find("swansong_bones")
    val pickaxe = find("swansong_pickaxe")
    val hatchet = find("swansong_hatchet")
    /** Ambush sea trolls killed (0-7; the eighth ends the fight). */
    val ambush = find("swansong_ambush")
}
