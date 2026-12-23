package org.rsmod.content.generic.locs.scar

import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Leviathan's handholds on the Scar's island (Wiki "Handholds (The Leviathan)": "used to enter the boss arena for
 * the Leviathan"). The Leviathan isn't built yet, so they stay shut: climbing them would land in an empty arena. Both
 * placed ones refuse: the south-western way in (2070,6368) and the north-eastern one (2091,6380), which only DT2 uses.
 * The boss's own arena binds the way in when he ships, and this script goes then.
 * The line is ours (authored): the Wiki quotes none for shut handholds.
 */
class ScarHandholds : PluginScript() {
    override fun ScriptContext.startup() {
        for (handholds in ScarHandholdLocs.all) onOpLoc1(handholds) { mes(SHUT) }
    }

    companion object {
        /** Authored. */
        const val SHUT: String = "You can't find a way to climb these handholds yet."
    }
}

internal object ScarHandholdLocs : LocReferences() {
    val way_in = find("leviathan_wall_climb_quest")
    val quest_exit = find("leviathan_wall_climb_quest_exit")
    val all = listOf(way_in, quest_exit)
}
