package org.rsmod.content.quests.dragonslayer2

import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/** Dragon Slayer II: the voyage to Ungael (ds2 170-180). Not built yet: the tests come first. */
class Ds2Voyage : PluginScript() {
    override fun ScriptContext.startup() {}

    companion object {
        /** The wrecked ship's deck, where Koschei wakes the player (real map, square 26,88). */
        val WRECK: CoordGrid = CoordGrid(1695, 5664, 1)
    }
}
