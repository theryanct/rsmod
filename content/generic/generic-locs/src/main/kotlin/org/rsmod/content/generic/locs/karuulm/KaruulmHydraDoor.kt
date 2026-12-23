package org.rsmod.content.generic.locs.karuulm

import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Alchemical Hydra's door (both halves, Open and Quick-open) stays shut until the boss is built: behind it is
 * his empty chamber. Without this the generic door fallback would swing it open (it pairs each half with its
 * `_open` variant). The boss's own arena binds the door when he ships, and this script goes then.
 * The line is ours (authored): the Wiki quotes none for a shut door here.
 */
class KaruulmHydraDoor : PluginScript() {
    override fun ScriptContext.startup() {
        for (door in HydraDoorLocs.halves) {
            onOpLoc1(door) { refuse() }
            onOpLoc2(door) { refuse() }
        }
    }

    private fun ProtectedAccess.refuse() {
        mes(SHUT)
    }

    companion object {
        /** Authored. */
        const val SHUT: String = "The door won't open."
    }
}

internal object HydraDoorLocs : LocReferences() {
    val door = find("karuulm_hydra_room_door")
    val door_m = find("karuulm_hydra_room_door_m")
    val halves = listOf(door, door_m)
}
