package org.rsmod.content.generic.locs.scar

import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The north-eastern handholds in the Leviathan's arena (2091,6380). Wiki "Handholds (The Leviathan)": they "are only
 * used during Desert Treasure II in order to claim Perseriya's medallion"; DT2 isn't built, so they stay shut. The
 * south-western ones (2070,6368), the way in, are the Leviathan's arena's (specs/leviathan.toml `entry`).
 * The line is ours (authored): the Wiki quotes none for shut handholds.
 */
class ScarHandholds : PluginScript() {
    override fun ScriptContext.startup() {
        onOpLoc1(ScarHandholdLocs.quest_exit) { mes(SHUT) }
    }

    companion object {
        /** Authored. */
        const val SHUT: String = "You can't find a way to climb these handholds yet."
    }
}

internal object ScarHandholdLocs : LocReferences() {
    val quest_exit = find("leviathan_wall_climb_quest_exit")
}
