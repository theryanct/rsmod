package org.rsmod.content.skills.agility

import org.rsmod.api.type.builders.bas.BasBuilder
import org.rsmod.api.type.refs.category.CategoryReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.type.bas.UnpackedBasType
import org.rsmod.game.type.category.CategoryType
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.seq.SeqType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.game.type.varp.VarpType

object AgilityLocs : LocReferences() {
    val byName: Map<String, LocType> =
        (AgilityData.obstacles.flatMap { it.locs } + AgilityData.shortcuts.flatMap { it.locs })
            .distinct()
            .associateWith { find(it) }
}

/** Quest varps / varbits that gate shortcuts (agility.tsv column 9). */
object AgilityQuestVarps : VarpReferences() {
    val byName: Map<String, VarpType> =
        AgilityData.shortcuts
            .mapNotNull { it.quest }
            .filter { !it.varbit }
            .map { it.name }
            .distinct()
            .associateWith { find(it) }
}

object AgilityQuestVarBits : VarBitReferences() {
    val byName: Map<String, VarBitType> =
        AgilityData.shortcuts
            .mapNotNull { it.quest }
            .filter { it.varbit }
            .map { it.name }
            .distinct()
            .associateWith { find(it) }
}

/** Objs shortcuts require (agility.tsv column 13). */
object AgilityItemObjs : ObjReferences() {
    val byName: Map<String, ObjType> =
        AgilityData.shortcuts
            .mapNotNull { it.items }
            .flatMap { it.worn + it.carried }
            .distinct()
            .associateWith { find(it) }
}

/** Obj categories shortcuts require worn (agility.tsv column 13, `worn:category:<name>`). */
object AgilityItemCategories : CategoryReferences() {
    val byName: Map<String, CategoryType> =
        AgilityData.shortcuts
            .mapNotNull { it.items }
            .flatMap { it.wornCategories }
            .distinct()
            .associateWith { find(it) }
}

object AgilitySeqs : SeqReferences() {
    val byName: Map<String, SeqType> =
        (AgilityData.obstacles.map { it.anim } + AgilityData.shortcuts.map { it.anim })
            .distinct()
            .associateWith { find(it) }
}

object AgilityObjs : ObjReferences() {
    val mark_of_grace = find("grace")
    /** Wiki "Ape Atoll Agility Course": the small/medium ninja monkey and Kruk greegrees. */
    val ninja_greegrees =
        listOf(
            find("mm_monkey_greegree_for_small_ninja_monkey"),
            find("mm_monkey_greegree_for_medium_ninja_monkey"),
            find("mm2_kruk_greegree"),
        )
}

/** Crossing anims that must hold for the whole crossing (see [AgilityBas]). */
object AgilityCrossingSeqs : SeqReferences() {
    val logbalance = find("human_walk_logbalance")
    val sidestep = find("human_walk_sidestepl")
    val monkeybars = find("human_monkeybars_walk")
    val tunnel = find("agilty_shortcut_tunnel_walk")
    val crawl = find("human_crawling")
}

/**
 * Temporary base anim sets for crossings: every ready/turn/walk/run anim is the crossing anim.
 * The player is then WALKED across one tile per tick ([agilityCross]), so the client plays the
 * crossing anim as its walk anim (OSRS swaps the BAS the same way). Swapping the BAS under an
 * exactmove does not work: the client keeps the movement anim it had when the exactmove began.
 * Ids are server-side only (bas.sym 1-5).
 */
object AgilityBas : BasBuilder() {
    val logbalance = crossing("agility_logbalance") { AgilityCrossingSeqs.logbalance }
    val sidestep = crossing("agility_sidestep") { AgilityCrossingSeqs.sidestep }
    val monkeybars = crossing("agility_monkeybars") { AgilityCrossingSeqs.monkeybars }
    val tunnel = crossing("agility_tunnel") { AgilityCrossingSeqs.tunnel }
    val crawl = crossing("agility_crawl") { AgilityCrossingSeqs.crawl }

    /** Crossing anim name (agility.tsv) -> its base anim set. */
    val byAnim: Map<String, UnpackedBasType> =
        mapOf(
            "human_walk_logbalance" to logbalance,
            "human_walk_sidestepl" to sidestep,
            "human_monkeybars_walk" to monkeybars,
            "agilty_shortcut_tunnel_walk" to tunnel,
            "human_crawling" to crawl,
        )

    private fun crossing(name: String, seq: () -> SeqType) =
        build(name) {
            readyAnim = seq()
            turnAnim = seq()
            walkAnim = seq()
            walkAnimBack = seq()
            walkAnimLeft = seq()
            walkAnimRight = seq()
            runAnim = seq()
        }
}
