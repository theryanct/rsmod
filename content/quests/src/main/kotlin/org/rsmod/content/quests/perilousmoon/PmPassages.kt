package org.rsmod.content.quests.perilousmoon

import org.rsmod.content.generic.locs.transports.TransportPassages
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.perilousmoon.PerilousMoons.Companion.PERILOUS_MOONS
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid

/**
 * Perilous Moons' two stage moves on the Neypotzli passages (Quest Helper): through the surface passage into Cam
 * Torum 5 -> 6, through Cam Torum's north passage into the ruins 7 -> 8. The rows themselves stay generic-locs'
 * (loc_transports_hand.tsv); [TransportPassages] tells us the player went through and stands on the target. Only
 * from exactly those stages; every other stage passes as before. Nothing here refuses: the ways out are never
 * refused, and the ways in get their refusals only with the whole quest.
 */
internal object PmPassages {
    /** The surface passage's row (1435,3129 -> 1439,9509, Cam Torum's gate). */
    val SURFACE: CoordGrid = CoordGrid(1435, 3129, 0)

    /** Cam Torum's north passage's row (1439,9600 -> 1440,9615, the ruins). */
    val RUINS: CoordGrid = CoordGrid(1439, 9600, 1)

    fun register() {
        val telebox = PmLocs.telebox.id
        TransportPassages.register(OWNER, telebox, SURFACE, arrived = { move(it, PerilousMoons.CAM_TORUM, PerilousMoons.CAM_TORUM_2) })
        TransportPassages.register(OWNER, telebox, RUINS, arrived = { move(it, PerilousMoons.TO_NEYPOTZLI, PerilousMoons.MURALS) })
    }

    private fun move(player: Player, from: Int, to: Int) {
        if (player.questState(PERILOUS_MOONS) == from) player.setQuestState(PERILOUS_MOONS, to)
    }

    private const val OWNER = "Perilous Moons"
}
