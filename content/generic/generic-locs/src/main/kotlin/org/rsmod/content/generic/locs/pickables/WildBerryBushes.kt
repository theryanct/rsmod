package org.rsmod.content.generic.locs.pickables

import jakarta.inject.Inject
import org.rsmod.api.config.refs.synths
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The wild berry bushes south-east of Varrock (cadava berries for Romeo & Juliet, redberries for
 * redberry pies): "Pick-from" takes one berry and steps the bush down a
 * stage (2 -> 1 -> 0 berries); each picked stage grows back after [RESPAWN_TICKS]. The farming
 * patch bushes (`*_bush_berry_N`) are the farming module's.
 */
class WildBerryBushes @Inject constructor(private val locRepo: LocRepository) : PluginScript() {
    override fun ScriptContext.startup() {
        bind(berry_bush_locs.cadava, berry_bush_objs.cadava_berries, "cadava berries")
        bind(berry_bush_locs.redberry, berry_bush_objs.redberries, "redberries")
    }

    private fun ScriptContext.bind(stages: List<LocType>, berries: ObjType, name: String) {
        for ((index, stage) in stages.withIndex()) {
            val next = stages.getOrNull(index + 1)
            onOpLoc1(stage) { pick(it.loc, next, berries, name) }
        }
    }

    private fun ProtectedAccess.pick(bush: BoundLocInfo, next: LocType?, berries: ObjType, name: String) {
        if (next == null) {
            mes("There are no berries on this bush at the moment.")
            return
        }
        if (inv.isFull()) {
            mes("You don't have enough inventory space.")
            return
        }
        invAdd(inv, berries)
        locRepo.change(bush, next, RESPAWN_TICKS)
        soundSynth(synths.pick)
        mes("You pick some $name.")
    }

    private companion object {
        const val RESPAWN_TICKS = 100
    }
}

internal typealias berry_bush_locs = BerryBushLocs

internal object BerryBushLocs : LocReferences() {
    /** Bush stages, full to empty. */
    val cadava =
        listOf(
            find("fai_varrock_cadavabush_2"),
            find("fai_varrock_cadavabush_1"),
            find("fai_varrock_cadavabush_0"),
        )
    val redberry =
        listOf(
            find("fai_varrock_redberrybush_2"),
            find("fai_varrock_redberrybush_1"),
            find("fai_varrock_redberrybush_0"),
        )
}

internal typealias berry_bush_objs = BerryBushObjs

internal object BerryBushObjs : ObjReferences() {
    val cadava_berries = find("cadavaberries")
    val redberries = find("redberries")
}
