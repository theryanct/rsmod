package org.rsmod.content.generic.locs.ghorrock

import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The medallion gate west of Duke Sucellus's gates (dt2_ghorrock_medallion_gate 49140 at 3023,6425, the room with
 * the medallion chest 49116). Wiki "Duke Sucellus": the odd key that opens it drops only from his Desert Treasure II
 * form; DT2 isn't built (rsmod-backlog#1466), so the gate stays shut. Without this binding the door fallback would
 * swing it open like any unscripted gate. It goes when DT2 is built.
 * The line is ours (authored).
 */
class GhorrockMedallionGate : PluginScript() {
    override fun ScriptContext.startup() {
        onOpLoc1(GhorrockMedallionGateLocs.gate) { mes(LOCKED) }
    }

    companion object {
        /** Authored. */
        const val LOCKED: String = "The gate is locked."
    }
}

internal object GhorrockMedallionGateLocs : LocReferences() {
    val gate = find("dt2_ghorrock_medallion_gate")
}
