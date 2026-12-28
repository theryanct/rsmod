package org.rsmod.content.quests.depthsofdespair

import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences

// Every cache ref The Depths of Despair uses (re-check after cache updates).

internal object TdodNpcs : NpcReferences() {
    /* Hosidius house: the op-less multinpc bases (on `akd`, 0 here) and the shown children. */
    val lord = find("hosidiusquest_lord")
    val lord_vis = find("hosidiusquest_lord_vis")
    val lady = find("hosidiusquest_lady")
    val lady_vis = find("hosidiusquest_lady_vis")
    val butler = find("hosidiusquest_butler")
    val chef = find("hosidiusquest_chef")

    /** Artur at home: base on `hosidiusquest_artur_vis` (1 shows [son]). */
    val son_home = find("hosidiusquest_son_home")
    val son = find("hosidiusquest_son")
    val son_caves = find("hosidiusquest_son_caves")

    val librarian = find("hosidiusquest_librarian")
    val snake = find("hosidiusquest_snake")
}

internal object TdodObjs : ObjReferences() {
    val book = find("hosidiusquest_book")
    val accord = find("hosidiusquest_accord")
    val page = find("veos_memoirs_hos_page")
    val coins = find("coins")
}

internal object TdodLocs : LocReferences() {
    val cave_entrance = find("hosidiusquest_cave_entrance")
    val cave_exit = find("hosidiusquest_cave_exit")
    val rope_top = find("hosidiusquest_rope_top")
    val rope_bottom = find("hosidiusquest_rope_bottom")
    val crack_in = find("hosidiusquest_crackin")
    val crack_out = find("hosidiusquest_crackout")
    val chest = find("hosidiusquest_chest")
}

internal object TdodVarBits : VarBitReferences() {
    /** Quest progress (varp `hosidiusquest_main` bits 0-5; cache db end state 11). */
    val progress = find("hosidiusquest")
    /** Set once the page is in Kharedst's memoirs (clientofkourend KharedstsMemoirs). */
    val memoir_page = find("hosidius_page")
    /** Bit 8: Artur is back home (shows `hosidiusquest_son`). */
    val artur_vis = find("hosidiusquest_artur_vis")
}

internal object TdodSeqs : SeqReferences() {
    val pickup = find("human_pickupfloor")
    val climb = find("human_reachforladder")
    val squeeze = find("hole_squeeze")
}
