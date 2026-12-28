package org.rsmod.content.skills.fletching

import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.seq.SeqType

object FletchingObjs : ObjReferences() {
    val knife: ObjType = find("knife")
    val hammer: ObjType = find("hammer")
    val chisel: ObjType = find("chisel")

    val byName: Map<String, ObjType> =
        FletchingData.recipes
            .flatMap { recipe -> recipe.materials.map { it.obj } + recipe.product }
            .distinct()
            .associateWith { find(it) }
}

object FletchingSeqs : SeqReferences() {
    val byName: Map<String, SeqType> =
        FletchingData.recipes.mapNotNull { it.anim }.distinct().associateWith { find(it) }
}

object FletchingQueues : QueueReferences() {
    val fletching = find("fletching")
}

/**
 * Quest gates on fletching recipes (cache varbits): Zogre Flesh Eaters unlocks (`zombie_ogre`) and
 * The Birds and the Wasps' quest varbit (wasp darts).
 */
/**
 * Slayer reward unlocks, as the slayer module's SlayerUnlockVarps: bit n of slayer_rewards_unlocks (n < 32)
 * (rev 243 slayer_unlock dbrows, slayer_unlocks.tsv).
 */
object FletchingVarps : VarpReferences() {
    val slayer_unlocks = find("slayer_rewards_unlocks")
}

object FletchingVarBits : VarBitReferences() {
    val brutal = find("thzfe_makebrutalarrow")
    val comp_bow = find("thzfe_makecompozogrebow")
    val baw = find("baw")
}
