package org.rsmod.content.skills.farming

import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.entity.Player

/**
 * The Kelda Hops Patch in Keldagrim's palace garden (OSRS Wiki "Kelda hops", "Kelda seed"), a quest
 * patch for Forgettable Tale...: rake its three weed stages, plant 4 kelda seeds (17 Farming, seed
 * dibber, 9 xp), and 20 minutes later (4 stages of 5) harvest one Kelda hops (10 xp); it doesn't
 * regrow and never needs water or compost. [Farming] runs it (rake, plant, growth on its refresh
 * timer, harvest); the quest decides who may plant through [KeldaHopsHooks].
 *
 * State: the cache varbit `forget_farming` (0-2 weeds, 3 weeded and empty, 4 seeds, 5-7 growing,
 * 8 grown) picks the patch's multiloc child; the planting minute is saved in a server varp, so the
 * hops also grow while logged out (in OSRS a relog restarts the 20 minutes).
 */
public object KeldaHopsHooks {
    /** Whether the player may plant here (Rind the gardener's permission). */
    public var mayPlant: (Player) -> Boolean = { false }

    /** Runs instead of planting while [mayPlant] is false. */
    public var refused: suspend ProtectedAccess.() -> Unit = {
        mes("You don't have permission to use this patch.") // authored
    }

    /** Called after the seeds are planted / when the hops are picked. */
    public var onPlanted: (Player) -> Unit = {}
    public var onHarvested: (Player) -> Unit = {}

    /** Called once when the hops finish growing (Farming already sent the chat message). */
    public var onGrown: (Player) -> Unit = {}
}

internal object KeldaData {
    const val WEEDED = 3
    const val SEEDED = 4
    const val GROWN = 8
    const val STAGE_MINUTES = 5
    const val SEEDS = 4
    const val LEVEL = 17
    const val PLANT_XP = 9.0
    const val HARVEST_XP = 10.0

    /** Wiki (Transcript:Forgettable Tale..., "When the Kelda hops are grown"). */
    const val GROWN_MESSAGE = "Perhaps I should take a look and see if my Kelda hops have grown..."
}

internal object KeldaLocs : LocReferences() {
    /** The multiloc on `forget_farming`. */
    val patch = find("farming_hops_patch_keldagrim")
    val weeds = listOf(find("kelda_hop_patch_weeds_3"), find("kelda_hop_patch_weeds_2"), find("kelda_hop_patch_weeds_1"))
    val growing = listOf(find("kelda_hops_seed"), find("kelda_hops_1"), find("kelda_hops_2"), find("kelda_hops_3"))
    val grown = find("kelda_hops_fullygrown")
}

internal object KeldaObjs : ObjReferences() {
    val seed = find("kelda_hop_seed")
    val hops = find("kelda_hops")
}

internal object KeldaVarBits : VarBitReferences() {
    val patch = find("forget_farming")
}

/** Server varp (skilling id 65989, saved): the minute the kelda seeds were planted. */
internal object KeldaVarps : VarpReferences() {
    val planted = find("farming_kelda_planted")
}

internal object KeldaVarpBuilds : VarpBuilder() {
    init {
        build("farming_kelda_planted")
    }
}

/** Listeners run on every farming refresh (login and every few seconds), keyed by owner. */
public object FarmingHooks {
    private val listeners = LinkedHashMap<String, (Player) -> Unit>()

    public val onRefresh: Collection<(Player) -> Unit>
        get() = listeners.values

    /** Adds (or, on a re-boot, replaces) [owner]'s listener. */
    public fun register(owner: String, listener: (Player) -> Unit) {
        listeners[owner] = listener
    }
}
