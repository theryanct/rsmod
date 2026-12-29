package org.rsmod.content.generic.locs.pickables

import jakarta.inject.Inject
import org.rsmod.api.config.refs.seqs
import org.rsmod.api.config.refs.synths
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Wild plants picked with op1 "Pick" (rsmod-backlog#677).
 *
 * - Wild pineapple plants (Wiki "Pineapple Plant (wild)"): the Brimhaven plants "can grow up to five
 *   pineapples at a time" (the cache's `pineapple_plant` .. `pineapple_plant_one`, one fewer per pick),
 *   the Ape Atoll ones "only ever grow one pineapple at a time" (`mm_pineapple_plant_one`). A pick
 *   "will only take a single game tick", and "once picked, the plant takes 5 minutes to regrow": the
 *   plant returns to its map form [REGROW_TICKS] after the last pick. An empty plant (the Wiki's
 *   picked id 1413, `pineapple_plant_no_pineapples`) says "There are no pineapples left on this plant."
 * - Damiana (Wiki "Damiana", Tal Teklan): gives one Damiana leaves per pick. The Wiki gives no
 *   depletion, so the shrub stays (as the Wiki has it: no picked form).
 * - Draynor Manor's cabbages (Wiki "Cabbage (Draynor Manor)", loc `draynor_magic_cabbage`): give the
 *   Draynor Manor cabbage (`magic_cabbage`) and respawn "in 50 to 100 ticks ... depending on world
 *   population"; ours takes the middle, [CABBAGE_RESPAWN_TICKS].
 *
 * Authored (not Wiki): the pick and full-inventory messages except the empty plant's, and the anim
 * (the floor pick the other crops use).
 */
class WildPickables
@Inject
constructor(private val objRepo: ObjRepository, private val locRepo: LocRepository) : PluginScript() {
    override fun ScriptContext.startup() {
        val brimhaven = WildPickLocs.brimhaven_pineapples
        for ((index, plant) in brimhaven.withIndex()) {
            val next = brimhaven.getOrNull(index + 1) ?: WildPickLocs.pineapple_empty
            onOpLoc1(plant) { pickPineapple(it.loc, next) }
        }
        onOpLoc1(WildPickLocs.ape_atoll_pineapple) { pickPineapple(it.loc, WildPickLocs.pineapple_empty) }
        onOpLoc1(WildPickLocs.pineapple_empty) { mes("There are no pineapples left on this plant.") }

        onOpLoc1(WildPickLocs.damiana) {
            pick(it.loc, WildPickObjs.damiana_leaves, "You pick some damiana leaves.", respawn = null)
        }
        onOpLoc1(WildPickLocs.draynor_cabbage) {
            pick(it.loc, WildPickObjs.magic_cabbage, "You pick a cabbage.", respawn = CABBAGE_RESPAWN_TICKS)
        }
    }

    private suspend fun ProtectedAccess.pickPineapple(plant: BoundLocInfo, next: LocType) {
        arriveDelay()
        if (inv.isFull()) {
            mes("You don't have room for this pineapple.")
            return
        }
        anim(seqs.human_pickupfloor)
        locRepo.change(plant, next, REGROW_TICKS)
        mes(if (next == WildPickLocs.pineapple_empty) "You pick the last pineapple from the plant." else "You pick a pineapple.")
        soundSynth(synths.pick)
        invAddOrDrop(objRepo, WildPickObjs.pineapple)
    }

    private suspend fun ProtectedAccess.pick(loc: BoundLocInfo, obj: ObjType, message: String, respawn: Int?) {
        arriveDelay()
        if (inv.isFull()) {
            mes("You don't have enough inventory space.")
            return
        }
        anim(seqs.human_pickupfloor)
        playerWalkWithMinDelay(loc.coords)
        if (respawn != null) locRepo.del(loc, respawn)
        mes(message)
        soundSynth(synths.pick)
        invAddOrDrop(objRepo, obj)
    }

    private companion object {
        /** Wiki: "Once picked, the plant takes 5 minutes to regrow." (500 ticks of 0.6 s) */
        const val REGROW_TICKS = 500

        /** Wiki: 50 to 100 ticks by world population; the middle. */
        const val CABBAGE_RESPAWN_TICKS = 75
    }
}

internal object WildPickLocs : LocReferences() {
    /** Brimhaven's plants, full (five) down to one (cache 1408-1412). */
    val brimhaven_pineapples =
        listOf(
            find("pineapple_plant"),
            find("pineapple_plant_four"),
            find("pineapple_plant_three"),
            find("pineapple_plant_two"),
            find("pineapple_plant_one"),
        )
    val ape_atoll_pineapple = find("mm_pineapple_plant_one")
    val pineapple_empty = find("pineapple_plant_no_pineapples")
    val damiana = find("damiana_shrub")
    val draynor_cabbage = find("draynor_magic_cabbage")
}

internal object WildPickObjs : ObjReferences() {
    val pineapple = find("pineapple")
    val damiana_leaves = find("damiana_leaves")
    val magic_cabbage = find("magic_cabbage")
}
