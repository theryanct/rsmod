package org.rsmod.content.generic.locs.transports

import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The elevator on the summit of Mount Karuulm (OSRS Wiki "Elevator": Activate, "Going down...")
 * into the Karuulm Slayer Dungeon's entrance chamber (the Tasakaal), and the chamber's cave exit
 * back up. Neither has a Shortest Path transport row, so nothing moved the player (The Ascent of
 * Arceuus needs the Tasakaal). The landing tiles are ours: the chamber's open floor just north of
 * the cave exit, and the elevator platform. // authored (landing tiles)
 */
class KaruulmElevator : PluginScript() {
    override fun ScriptContext.startup() {
        onOpLoc1(KaruulmLocs.elevator) { ride(DUNGEON) }
        onOpLoc1(KaruulmLocs.cave_exit) { ride(SUMMIT) }
    }

    private suspend fun ProtectedAccess.ride(dest: CoordGrid) {
        arriveDelay()
        delay(1)
        telejump(dest)
    }

    internal companion object {
        /** Karuulm Slayer Dungeon entrance chamber, north of the cave exit (1311,10185). */
        val DUNGEON: CoordGrid = CoordGrid(1311, 10188, 0)

        /** The elevator platform on the summit (the elevator's centre tile, 1311,3807). */
        val SUMMIT: CoordGrid = CoordGrid(1311, 3807, 0)
    }
}

internal object KaruulmLocs : LocReferences() {
    val elevator = find("brimstone_elevator_central_tile")
    val cave_exit = find("brimstone_dungeon_exit")
}
