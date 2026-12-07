package org.rsmod.content.quests.legends

import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varp.VarpReferences

internal object LegendsVarps : VarpReferences() {
    /** The quest varp (Quest Helper LegendsQuest: 0..75). */
    val quest = find("legendsquest")

    /** Server varp (world 65830): [LegendsQuest] progress bits (map sections, ...). */
    val progress = find("legends_progress")
}

internal object LegendsVarpBuilds : VarpBuilder() {
    init {
        build("legends_progress")
    }
}

internal object LegendsNpcs : NpcReferences() {
    val guard1 = find("legends_guild_guard1")
    val guard2 = find("legends_guild_guard2")
    val radimus = find("radimus_erkle")
    val forester_m = find("jungleforester_m")
    val forester_f = find("jungleforester_f")
    val gujuo = find("gujuo")

    val guards = listOf(guard1, guard2)
    val foresters = listOf(forester_m, forester_f)
}

internal object LegendsObjs : ObjReferences() {
    val notes = find("thkaramjamap")
    val notes_complete = find("thkaramjamapcomp")
    val machete = find("machette")
    val papyrus = find("papyrus")
    val charcoal = find("charcoal")
    val bullroarer = find("bullroarer")
    val coins = find("coins")
}

internal object LegendsLocs : LocReferences() {
    val gate_left = find("legendsguildgatel")
    val gate_right = find("legendsguildgater")
    val cupboard_open = find("legends_cupboardopen")
}

internal object LegendsSeqs : SeqReferences() {
    val swing = find("human_bullroarer")
}
