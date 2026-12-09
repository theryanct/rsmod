package org.rsmod.content.quests.tearsofguthix

import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.content.ContentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences

// Every cache ref Tears of Guthix uses (re-check after cache updates).

internal object TogNpcs : NpcReferences() {
    /** Spawned over the chasm; multinpc on `tog_juna_bowl` (0 no ops, else [light_creature_op]). */
    val light_creature = find("tog_light_creature")
    val light_creature_op = find("tog_light_creature_op")
    /** Juna is a loc; this npc only supplies her chathead. */
    val juna_dummy = find("tog_juna_dummy")
}

internal object TogLocs : LocReferences() {
    /** Juna's multilocs on `tog_juna_bowl`: 0-1 Talk-to only, 2-3 Talk-to + Story. */
    val juna_1op = find("tog_juna_1op")
    val juna_2ops = find("tog_juna_2ops")
    val weeping_wall = find("tog_weepingwall")
    val tears_good_r = find("tog_weeping_wall_good_r")
    val tears_bad_r = find("tog_weeping_wall_bad_r")
    val tears_off_r = find("tog_weeping_wall_off_r")
    val tears_good_l = find("tog_weeping_wall_good_l")
    val tears_bad_l = find("tog_weeping_wall_bad_l")
    val tears_off_l = find("tog_weeping_wall_off_l")
    val magic_rocks =
        listOf(
            find("tog_blue_stone_rocks1"),
            find("tog_blue_stone_rocks2"),
            find("tog_blue_stone_rocks3"),
        )
    /** The Rimmington lamp oil still (both forms). */
    val oil_stills = listOf(find("lamp_oil_still"), find("lamp_oil_still_0"))
}

internal object TogObjs : ObjReferences() {
    val stone = find("tog_stone")
    val bowl = find("tog_bowl")
    val chisel = find("chisel")
    val tinderbox = find("tinderbox")
    val sapphire = find("sapphire")
    val lens = find("bullseye_lantern_lens")
    val bullseye_nolens = find("bullseye_lantern_nolens")
    val bullseye_empty = find("bullseye_lantern_empty")
    val bullseye_unlit = find("bullseye_lantern_unlit")
    val bullseye_lit = find("bullseye_lantern_lit")
    val sapphire_empty = find("tog_sapphire_lantern_empty")
    val sapphire_unlit = find("tog_sapphire_lantern_unlit")
    val sapphire_lit = find("tog_sapphire_lantern_lit")
}

internal object TogContent : ContentReferences() {
    val pickaxe = find("mining_pickaxe")
}

internal object TogSeqs : SeqReferences() {
    val lean_forward = find("tog_lean_forward_bowl")
    val drink = find("tog_drink_bowl")
    val float_across = find("tog_player_float_across")
}

internal object TogInterfaces : InterfaceReferences() {
    val sidepanel = find("tog_sidepanel")
}

internal object TogVarBits : VarBitReferences() {
    /** The quest varbit (bits 0-1 of `tog_minigame`); db end state 2. */
    val juna_bowl = find("tog_juna_bowl")
    val collecting = find("tog_minigame_collecting")
    val tears = find("tog_tears_collected")
    /** Bits 10-19 of `qp_total`: the tears interface's time bar. */
    val countdown = find("tog_countdown")
}

internal object TogVarps : VarpReferences() {
    /** Server varp (65977, saved): the UTC epoch day of the last visit to the tears. */
    val last_play = find("tog_last_play")
    /** Server varp (65978, saved): 1 while in the cave (a logout there is sent back out on login). */
    val in_cave = find("tog_in_cave")
}

internal object TogVarpBuilds : VarpBuilder() {
    init {
        build("tog_last_play")
        build("tog_in_cave")
    }
}

internal object TogTimers : TimerReferences() {
    /** Custom timer (65615): the per-tick tears clock while collecting. */
    val collect = find("tog_collect")
}
