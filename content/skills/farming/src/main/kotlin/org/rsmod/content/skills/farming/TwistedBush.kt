package org.rsmod.content.skills.farming

import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onOpLoc5
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Wiki "Twisted bush": a commemorative bush outside the Farming Guild (members; no requirements),
 * marking the twisted bow glitch. Search (cache `twisted_bow_bush` op5) gives the Wiki message
 * "You don't find anything." and nothing else.
 */
class TwistedBush : PluginScript() {
    override fun ScriptContext.startup() {
        if (!isLocOpBound(TwistedBushLocs.bush, 5)) {
            onOpLoc5(TwistedBushLocs.bush) { mes(SEARCH_MESSAGE) }
        }
    }

    companion object {
        /** Wiki "Twisted bush": the Search message. */
        const val SEARCH_MESSAGE = "You don't find anything."
    }
}

internal object TwistedBushLocs : LocReferences() {
    /** Loc 34712 "Twisted bush" (map square 4922). */
    val bush = find("twisted_bow_bush")
}
