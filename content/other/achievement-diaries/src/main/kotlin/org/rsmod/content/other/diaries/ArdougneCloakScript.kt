package org.rsmod.content.other.diaries

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.refs.params
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpHeldLabel
import org.rsmod.api.script.onOpWorn2
import org.rsmod.api.script.onOpWorn3
import org.rsmod.api.script.onOpWorn4
import org.rsmod.api.script.onOpWorn5
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.type.refs.synth.SynthReferences
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Ardougne cloak 1 (Ardougne Easy reward, OSRS Wiki "Ardougne cloak 1"): unlimited teleports to
 * the Ardougne (Kandarin) Monastery, "Monastery Teleport" in the inventory and "Kandarin
 * Monastery" worn; up to level 20 Wilderness like other teleport items.
 */
class ArdougneCloakScript @Inject constructor(private val objTypes: ObjTypeList) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        if (!onOpHeldLabel(objTypes, ArdyObjs.cloak_1, "Monastery Teleport") { monastery() }) {
            logger.warn { "Ardougne cloak 1: no free \"Monastery Teleport\" op." }
        }
        val unpacked = objTypes[ArdyObjs.cloak_1]
        val slot = WEAR_OPS.indexOfFirst { unpacked.paramOrNull(it).equals(WORN_LABEL, ignoreCase = true) }
        when (slot + 2) {
            2 -> onOpWorn2(ArdyObjs.cloak_1) { monastery() }
            3 -> onOpWorn3(ArdyObjs.cloak_1) { monastery() }
            4 -> onOpWorn4(ArdyObjs.cloak_1) { monastery() }
            5 -> onOpWorn5(ArdyObjs.cloak_1) { monastery() }
            else -> logger.warn { "Ardougne cloak 1: no worn \"$WORN_LABEL\" op." }
        }
    }

    private suspend fun ProtectedAccess.monastery() {
        if (org.rsmod.api.player.area.AreaBlocks.teleportBlocked(player)) return
        if (wildernessLevel(player.coords) > MAX_WILDERNESS) {
            mes("You can't use this teleport after level $MAX_WILDERNESS Wilderness.")
            return
        }
        anim(CloakSeqs.teleport)
        spotanim(CloakSpots.teleport, height = SPOT_HEIGHT)
        soundSynth(CloakSynths.teleport)
        delay(TELEPORT_DELAY)
        // Wiki: a 5x5 area outside the monastery's west door.
        telejumpNear(MONASTERY, radius = 2)
        resetAnim()
        spotanim(null)
    }

    private fun wildernessLevel(coords: CoordGrid): Int {
        if (coords.x !in 2944..3391) return 0
        return when (coords.z) {
            in 3520..3967 -> (coords.z - 3520) / 8 + 1
            in 9920..10367 -> (coords.z - 9920) / 8 + 1
            else -> 0
        }
    }

    private companion object {
        const val WORN_LABEL = "Kandarin Monastery"
        const val MAX_WILDERNESS = 20
        const val TELEPORT_DELAY = 3
        const val SPOT_HEIGHT = 92
        /** The centre of the Wiki's landing area (2604-2609, 3219-3224). */
        val MONASTERY = CoordGrid(2606, 3221, 0)
        val WEAR_OPS = listOf(params.wear_op1, params.wear_op2, params.wear_op3, params.wear_op4)
    }
}

internal object CloakSeqs : SeqReferences() {
    val teleport = find("human_castteleport")
}

internal object CloakSpots : SpotanimReferences() {
    val teleport = find("teleport_casting")
}

internal object CloakSynths : SynthReferences() {
    val teleport = find("teleport_all")
}
