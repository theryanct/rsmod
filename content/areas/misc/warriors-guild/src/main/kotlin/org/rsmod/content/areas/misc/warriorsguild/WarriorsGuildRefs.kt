package org.rsmod.content.areas.misc.warriorsguild

import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.obj.ObjType

object WarriorsGuildLocs : LocReferences() {
    /** The magical animator's centre plate (op1 Animate); both animators are this loc. */
    val animator = find("warguild_animator_cent")

    /**
     * The double doors of the animation room (level 0) and of the cyclops room (level 2): the same
     * two loc types on both floors.
     */
    val door_l = find("warguild_door_armour_l")
    val door_r = find("warguild_door_armour_r")

    /** The basement's door into the cyclops room (Lorelai's). */
    val basement_door = find("warguild_basement_door")
}

object WarriorsGuildNpcs : NpcReferences() {
    val shanomi = find("warguild_shanomi")
    val kamfreena = find("warguild_kamfreena")

    /** The top floor's cyclopes: level 56 (odd) and level 76 (even). */
    val cyclopes: List<NpcType> = (1..6).map { find("warguild_cyclops$it") }

    val lorelai = find("warguild_lorelai")
    val rory = find("warguild_cyclops_pet")

    /** The basement's cyclopes. */
    val basementCyclopes: List<NpcType> = (1..6).map { find("warguild_cyclops${it}_high") }
    val armours: Map<String, NpcType> =
        AnimatorSets.METALS.associateWith { find("warguild_${it}_armour") }
}

object WarriorsGuildObjs : ObjReferences() {
    val tokens = find("warguild_tokens")
    val helms: Map<String, ObjType> = AnimatorSets.METALS.associateWith { find("${it}_full_helm") }
    val bodies: Map<String, ObjType> = AnimatorSets.METALS.associateWith { find("${it}_platebody") }
    val legs: Map<String, ObjType> = AnimatorSets.METALS.associateWith { find("${it}_platelegs") }

    /** Bronze to dragon, in the order they are earned (cache: `<metal>_parryingdagger`). */
    val defenders: List<ObjType> =
        (AnimatorSets.METALS + "dragon").map { find("${it}_parryingdagger") }

    /**
     * Other forms that count as their metal (manager, 12-28): locked (l), ornamented (t) and both; every
     * Avernic defender counts as dragon. Broken ones do not count.
     */
    val defenderForms: List<Pair<ObjType, Int>> =
        AnimatorSets.METALS.mapIndexed { i, metal -> find("${metal}_parryingdagger_trouver") to i + 1 } +
            listOf(
                find("rune_parryingdagger_t") to 7,
                find("rune_parryingdagger_t_trouver") to 7,
                find("dragon_parryingdagger_trouver") to 8,
                find("dragon_parryingdagger_t") to 8,
                find("dragon_parryingdagger_t_trouver") to 8,
                find("infernal_defender") to 8,
                find("infernal_defender_trouver") to 8,
                find("infernal_defender_ghommal_5") to 8,
                find("infernal_defender_ghommal_5_trouver") to 8,
                find("infernal_defender_ghommal_6") to 8,
                find("infernal_defender_ghommal_6_trouver") to 8,
            )

    /**
     * Wiki: "attack skillcape or max cape" (Kamfreena, Lorelai). Only the plain max cape: Wiki "Max cape",
     * Variants: combining it "will remove almost all skillcape perks", and the Attack cape's is not among those
     * kept.
     */
    val freeCapes: List<ObjType> =
        listOf(
            find("skillcape_attack"),
            find("skillcape_attack_trimmed"),
            find("skillcape_max"),
            find("skillcape_max_worn"),
        )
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

    /**
     * The best defender ever brought to the cyclops door (1 bronze .. 8 dragon; 0 none), bits 3-6 of
     * warguild_games. Inferred by its name (defenders are `*_parryingdagger` in the cache) and range
     * (four bits). Only for Kamfreena's "I remember you...." when they are all lost.
     */
    val defenderEarned = find("warguild_dagger")

    /** Lorelai has seen a rune defender: her door is unlocked (bit 12 of warguild_games). */
    val basementAccess = find("warguild_basement_access")
}

object WarriorsGuildTimers : TimerReferences() {
    /** Custom (skilling block, 65900): the cyclops room's minute (tokens) and checks. Not saved. */
    val cyclops = find("warguild_cyclops_tick")
}
