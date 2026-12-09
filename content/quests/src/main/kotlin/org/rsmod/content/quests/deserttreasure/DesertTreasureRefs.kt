package org.rsmod.content.quests.deserttreasure

import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences

internal object DtNpcs : NpcReferences() {
    /** Asgarnia Smith: the spawned base (multinpc on `dt2`) and the shown child. */
    val asgarnia = find("fourdiamonds_indiana")
    /** The Bandit Camp's bandits (Talk-to). */
    val bandit = find("fourdiamonds_sword_bandit_free")
    val asgarnia_vis = find("fourdiamonds_indiana_vis")
    /** Terry Balando (The Dig Site's expert; shared through QuestTalk). */
    val terry = find("archaeological_expert")
    val bartender = find("fourdiamonds_bartender")
    /** Eblis: the spawned bases (multinpcs on the quest varbit) and the shown children. */
    val eblis_base = find("fourdiamonds_elder")
    val eblis = find("fd_elder_village")
    val eblis_mirrors_base = find("fourdiamonds_elder2")
    val eblis_mirrors = find("fd_elder_by_mirrors")
}

internal object DtLocs : LocReferences() {
    /** Eblis's scrying glasses east of the Bandit Camp (multilocs on `fd_mirror_present`). */
    val mirrors =
        listOf(
            find("sword_mirror1"),
            find("sword_mirror2"),
            find("sword_mirror3"),
            find("sword_mirror4"),
            find("sword_mirror5"),
            find("sword_mirror6"),
        )
    val mirrors_vis =
        listOf(
            find("fd_mirror1"),
            find("fd_mirror2"),
            find("fd_mirror3"),
            find("fd_mirror4"),
            find("fd_mirror5"),
            find("fd_mirror6"),
        )
}

internal object DtObjs : ObjReferences() {
    val etchings = find("four_diamonds_etchings")
    val translation = find("four_diamonds_translation_primer")
    val coins = find("coins")
    val beer = find("beer")
    val magic_logs = find("magic_logs")
    val steel_bar = find("steel_bar")
    val molten_glass = find("molten_glass")
    val ashes = find("ashes")
    val bones = find("bones")
    val charcoal = find("charcoal")
    val blood_rune = find("bloodrune")
}

internal object DtVarBits : VarBitReferences() {
    /** The quest state (Quest Helper's DesertTreasure: 0-15). */
    val quest = find("deserttreasure")
    val magic_logs = find("fd_magiclog")
    val steel_bars = find("fd_steelbar")
    val glass = find("fd_glass")
    val bones = find("fd_bones")
    val ash = find("fd_ash")
    val charcoal = find("fd_charcoal")
    val blood_rune = find("fd_bloodrune")
    val mirror_present = find("fd_mirror_present")
}
