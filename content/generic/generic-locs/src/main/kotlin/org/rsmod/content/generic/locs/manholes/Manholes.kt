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
 */
class Manholes
@Inject
constructor(private val locTypes: LocTypeList, private val locRepo: LocRepository) : PluginScript() {
    override fun ScriptContext.startup() {
        bind(ManholeLocs.closed, "Open") { open(it) }
        bind(ManholeLocs.open, "Close") { close(it) }
    }

    private suspend fun ProtectedAccess.open(loc: BoundLocInfo) {
        arriveDelay()
        locRepo.change(loc, ManholeLocs.open, OPEN_TICKS)
        mes("You pull back the cover from over the manhole.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.close(loc: BoundLocInfo) {
        arriveDelay()
        locRepo.change(loc, ManholeLocs.closed, OPEN_TICKS)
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
}
