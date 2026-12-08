package org.rsmod.content.skills.herblore

import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.type.obj.ObjType

internal object HerbloreObjs : ObjReferences() {
    val byName: Map<String, ObjType> =
        (HerbloreData.herbs.flatMap { listOf(it.grimy, it.clean) } +
                HerbloreData.unfinished.flatMap { listOf(it.herb, it.unf, it.base) } +
                HerbloreData.potions.flatMap { listOf(it.unf, it.secondary, it.product) } +
                HerbloreData.drinks.flatMap { it.doses } +
                HerbloreData.grinds.flatMap { listOf(it.source, it.product) } +
                HerbloreData.mixes.flatMap { listOf(it.potion, it.mix2, it.mix1) } +
                HerbloreData.doseMixes.flatMap { it.from + it.to + it.secondary } +
                listOf(
                    HerbloreData.VIAL,
                    HerbloreData.VIAL_WATER,
                    HerbloreData.PESTLE,
                    HerbloreData.ROE,
                    HerbloreData.CAVIAR,
                ) +
                // Guthix balance (Herblore.kt): restores, garlic, silver dust and both potion forms.
                (1..4).flatMap {
                    listOf("${it}dosestatrestore", "burgh_unfinished_guthix_balance_$it", "burgh_guthix_balance_$it")
                } +
                listOf("garlic", "silver_dust"))
            .distinct()
            .associateWith { find(it) }
}

internal object HerbloreSeqs : SeqReferences() {
    val mix = find("human_herbing_vial")
    val drink = find("human_eat")
    val fill = find("human_pickuptable")
    val grind = find("human_herbing_grind")
}

internal object HerbloreQueues : QueueReferences() {
    val make = find("herblore_make")
}

internal object HerbloreVarps : VarpReferences() {
    /** Druidic Ritual's quest varp (complete = 4), for the optional QuestGates check. */
    val druidquest = find("druidquest")

    /** Disease periods left (cache varp; Zogre Flesh Eaters' disease counts it down). */
    val disease = find("disease")
}

internal object HerbloreVarBits : VarBitReferences() {
    /**
     * Barbarian Training herblore lesson (cache varbit in `brut_base_1`): 0 untaught, 1 Otto
     * wants an attack mix, 2 he has it (every mix unlocked).
     */
    val brut_herb_potion = find("brut_herb_potion")

    /** Zogre Flesh Eaters: Sithik told you how to cure the disease (Relicym's balm). */
    val thzfe_makecuredisease = find("thzfe_makecuredisease")

    /** Zogre Flesh Eaters' quest varbit (complete = 14): Sanfew serum needs it (Wiki). */
    val zogre = find("zogre")

    /** In Aid of the Myreque's quest varbit (Quest Helper MYREQUE_2_QUEST): Guthix balance. */
    val myreque_2_quest = find("myreque_2_quest")
}
