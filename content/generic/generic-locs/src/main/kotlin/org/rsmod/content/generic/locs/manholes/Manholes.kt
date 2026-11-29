package org.rsmod.content.generic.locs.manholes

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Varrock (and Ardougne) sewer manholes: "Open" swaps the cover for the open manhole, "Close"
 * puts it back. Climb-down on the open one is the ladder fallback's (into the sewers below).
 * Ryan (b81): Open did nothing on the Varrock manhole south of the palace.
 * Also Port Piscarilius's manhole down to the Warrens (`piscquest_manhole_*`, OSRS Wiki "Manhole
 * (Port Piscarilius)": Open / Climb-down, Close; open to everyone, The Queen of Thieves uses it);
 * its Climb-down is a loc transport.
 */
class Manholes
@Inject
constructor(private val locTypes: LocTypeList, private val locRepo: LocRepository) : PluginScript() {
    override fun ScriptContext.startup() {
        for ((cover, hole) in ManholeLocs.pairs) {
            bind(cover, "Open") { open(it, hole) }
            bind(hole, "Close") { close(it, cover) }
        }
    }

    private suspend fun ProtectedAccess.open(loc: BoundLocInfo, hole: LocType) {
        arriveDelay()
        locRepo.change(loc, hole, OPEN_TICKS)
        mes("You pull back the cover from over the manhole.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.close(loc: BoundLocInfo, cover: LocType) {
        arriveDelay()
        locRepo.change(loc, cover, OPEN_TICKS)
        mes("You place the cover back over the manhole.") // Authored (not Wiki).
    }

    private fun ScriptContext.bind(
        loc: LocType,
        label: String,
        action: suspend ProtectedAccess.(BoundLocInfo) -> Unit,
    ) {
        when (locTypes[loc].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1) {
            1 -> onOpLoc1(loc) { action(it.loc) }
            2 -> onOpLoc2(loc) { action(it.loc) }
            3 -> onOpLoc3(loc) { action(it.loc) }
        }
    }

    private companion object {
        /** How long the manhole stays open before its cover is back (ticks), like a door. */
        const val OPEN_TICKS = 500
    }
}

internal object ManholeLocs : LocReferences() {
    val closed = find("manholeclosed")
    val open = find("manholeopen")
    val pisc_closed = find("piscquest_manhole_closed")
    val pisc_open = find("piscquest_manhole_open")

    /** (closed cover, open manhole) pairs. */
    val pairs: List<Pair<LocType, LocType>> = listOf(closed to open, pisc_closed to pisc_open)
}
