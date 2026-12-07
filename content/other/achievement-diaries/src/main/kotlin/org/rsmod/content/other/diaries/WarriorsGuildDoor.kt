package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Warriors' Guild front door (Burthorpe): entry needs a combined Attack and Strength of 130, or
 * 99 in either (Wiki). Falador Hard: "Enter the Warriors' Guild." Replaces the door's ungated
 * loc_transports.tsv rows (2877,3546 outside <-> 2876,3546 inside).
 */
class WarriorsGuildDoor @Inject constructor(private val diaries: AchievementDiaries) : PluginScript() {
    override fun ScriptContext.startup() {
        if (!isLocOpBound(WarriorsGuildLocs.front_door, 1)) {
            onOpLoc1(WarriorsGuildLocs.front_door) { door() }
        }
    }

    private suspend fun ProtectedAccess.door() {
        if (player.coords.x < OUTSIDE.x) {
            telejump(OUTSIDE)
            return
        }
        val attack = player.statBase(stats.attack)
        val strength = player.statBase(stats.strength)
        if (attack + strength < COMBINED && attack < MAX && strength < MAX) {
            // Transcript:Ghommal (the doorman's refusal).
            mes("Ghommal: You not pass. You too weedy.")
            return
        }
        delay(1)
        telejump(INSIDE)
        diaries.complete(player, DiaryTask.FaladorWarriorsGuild)
    }

    private companion object {
        const val COMBINED = 130
        const val MAX = 99
        val OUTSIDE = CoordGrid(2877, 3546, 0)
        val INSIDE = CoordGrid(2876, 3546, 0)
    }
}

internal object WarriorsGuildLocs : LocReferences() {
    val front_door = find("warguild_door_front")
}
