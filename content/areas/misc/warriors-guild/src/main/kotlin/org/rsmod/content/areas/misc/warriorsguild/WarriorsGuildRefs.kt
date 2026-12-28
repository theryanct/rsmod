package org.rsmod.content.areas.misc.warriorsguild

import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.obj.ObjType

object WarriorsGuildLocs : LocReferences() {
    /** The magical animator's centre plate (op1 Animate); both animators are this loc. */
    val animator = find("warguild_animator_cent")
}

object WarriorsGuildNpcs : NpcReferences() {
    val shanomi = find("warguild_shanomi")
    val armours: Map<String, NpcType> =
        AnimatorSets.METALS.associateWith { find("warguild_${it}_armour") }
}

object WarriorsGuildObjs : ObjReferences() {
    val tokens = find("warguild_tokens")
    val helms: Map<String, ObjType> = AnimatorSets.METALS.associateWith { find("${it}_full_helm") }
    val bodies: Map<String, ObjType> = AnimatorSets.METALS.associateWith { find("${it}_platebody") }
    val legs: Map<String, ObjType> = AnimatorSets.METALS.associateWith { find("${it}_platelegs") }
}

object WarriorsGuildSeqs : SeqReferences() {
    val animate = find("warguild_animate")
    val pickup = find("human_pickupfloor")
}

object WarriorsGuildVarBits : VarBitReferences() {
    /**
     * The set Shanomi holds (1-7, AnimatorSets order; 0 none), bits 9-11 of the saved varp
     * warguild_games. Inferred by its name and range: no client script reads it.
     */
    val armourType = find("warguild_armour_type")
}
