package org.rsmod.content.skills.firemaking.configs

import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.seq.SeqType

internal typealias firemaking_objs = FiremakingObjs

internal typealias firemaking_locs = FiremakingLocs

internal typealias firemaking_seqs = FiremakingSeqs

internal object FiremakingObjs : ObjReferences() {
    val tinderbox = find("tinderbox")
    val ashes = find("ashes")
    val logs = find("logs")
    val achey_tree_logs = find("achey_tree_logs")
    val oak_logs = find("oak_logs")
    val willow_logs = find("willow_logs")
    val teak_logs = find("teak_logs")
    val arctic_pine_logs = find("arctic_pine_log")
    val maple_logs = find("maple_logs")
    val mahogany_logs = find("mahogany_logs")
    val yew_logs = find("yew_logs")
    val magic_logs = find("magic_logs")
    val redwood_logs = find("redwood_logs")
    val jatoba_logs = find("jatoba_logs")
    val camphor_logs = find("camphor_logs")
    val ironwood_logs = find("ironwood_logs")
    val rosewood_logs = find("rosewood_logs")
}

/** Feeding and lighting retries: weak, so any walk or click stops them. */
internal object FiremakingQueues : QueueReferences() {
    val repeat = find("firemaking_repeat")
}

internal object FiremakingLocs : LocReferences() {
    val fire = find("fire")
}

internal object FiremakingSeqs : SeqReferences() {
    val human_createfire = find("human_createfire")

    /** Forestry campfire "Tend": the player feeding logs onto a fire (Ryan: not the tinderbox anim). */
    val tend_fire = find("forestry_campfire")
}

/** Standard bows and their barbarian fire-lighting animation (longbows share the shortbow's). */
internal object FiremakingBows : ObjReferences() {
    private val seqs = FiremakingBowSeqs

    val bows: List<Pair<ObjType, SeqType>> =
        listOf(
            find("shortbow") to seqs.normal,
            find("longbow") to seqs.normal,
            find("oak_shortbow") to seqs.oak,
            find("oak_longbow") to seqs.oak,
            find("willow_shortbow") to seqs.willow,
            find("willow_longbow") to seqs.willow,
            find("maple_shortbow") to seqs.maple,
            find("maple_longbow") to seqs.maple,
            find("yew_shortbow") to seqs.yew,
            find("yew_longbow") to seqs.yew,
            find("magic_shortbow") to seqs.magic,
            find("magic_longbow") to seqs.magic,
        )
}

internal object FiremakingBowSeqs : SeqReferences() {
    val normal = find("brut_player_firemaking_shortbow")
    val oak = find("brut_player_firemaking_oak_shortbow")
    val willow = find("brut_player_firemaking_willow_shortbow")
    val maple = find("brut_player_firemaking_maple_shortbow")
    val yew = find("brut_player_firemaking_yew_shortbow")
    val magic = find("brut_player_firemaking_magic_shortbow")
}

/**
 * Barbarian Training's Firemaking lesson (cache varbit, content/quests barbariantraining): 0
 * untaught, 1 taught (bow lighting allowed), 2 oak logs lit with a bow, 3 reported to Otto.
 */
internal object FiremakingBarbarianVarBits : VarBitReferences() {
    val fire = find("brut_fire")
}
