package org.rsmod.content.minigames.castlewars

import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences

internal object CwObjs : ObjReferences() {
    val cloak_saradomin = find("castlewars_cloak_saradomin")
    val cloak_zamorak = find("castlewars_cloak_zamorak")
    val ticket = find("castlewars_ticket")
    val banner_saradomin = find("castlewars_saradomin_banner")
    val banner_zamorak = find("castlewars_zamorak_banner")
}

internal object CwNpcs : NpcReferences() {
    val lanthus = find("castlewars_judge_model")
}
