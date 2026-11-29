package org.rsmod.content.other.skillcapes

import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences

/** Sailing's cape isn't in BaseObjs yet. */
internal object SkillcapeObjs : ObjReferences() {
    val sailing_cape = find("skillcape_sailing")
    val sailing_cape_t = find("skillcape_sailing_trimmed")
    val sailing_hood = find("skillcape_sailing_hood")
}

/** Skill masters whose Talk-to nothing else binds (this module binds it). */
internal object SkillcapeNpcs : NpcReferences() {
    val ajjat = find("warguild_ajjat")
    /** Spawned base (no ops of its own): `warguild_sloane_npc` is its visible child. */
    val sloane = find("warguild_sloane")
    val tafani = find("duel_nurse3")
    val brother_jered = find("brother_jered")
    val head_chef = find("head_chef")
    val master_fisher = find("master_fisher")
    val ignatius_vulcan = find("skillcapes_firemaster")
    val master_crafter = find("master_crafter")
    val gadrin = find("mguild_capeseller")
    /** The Feldip Hills hunting expert (the Wiki's Hunter cape seller). */
    val hunting_expert = find("hunting_jungle_information")
    val alwyn = find("prif_estate_agent")
    val brass_hand_harry = find("brass_hand_harry")
}
