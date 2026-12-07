package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.magicLvl
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Magic Guild's double doors (Yanille): entry needs 66 Magic (Wiki), leaving is free. The west
 * pair stands between x 2584 (outside) and 2585 (inside), the east pair between 2596 (inside) and
 * 2597 (outside), rows 3087-3088. Ardougne Hard: "Enter the Magic Guild." Bound here because
 * loc_transports.tsv's 66-magic rows are never used for "Open" (TransportFallback leaves doors to
 * DoorFallback, which swung them open for anyone).
 */
class MagicGuildDoor @Inject constructor(private val diaries: AchievementDiaries) : PluginScript() {
    override fun ScriptContext.startup() {
        for (door in listOf(MagicGuildLocs.door_l, MagicGuildLocs.door_r)) {
            if (!isLocOpBound(door, 1)) onOpLoc1(door) { pass(it.loc.coords) }
        }
    }

    /** [door]: the clicked leaf's tile; the crossing keeps its row (3087 or 3088). */
    private suspend fun ProtectedAccess.pass(door: CoordGrid) {
        val c = player.coords
        val west = door.x <= MIDDLE
        if (c.x in WEST_INSIDE..EAST_INSIDE) {
            telejump(CoordGrid(if (west) WEST_OUTSIDE else EAST_OUTSIDE, door.z, door.level))
            return
        }
        if (player.magicLvl < MAGIC) {
            mes("You need a Magic level of $MAGIC to do that.")
            return
        }
        delay(1)
        telejump(CoordGrid(if (west) WEST_INSIDE else EAST_INSIDE, door.z, door.level))
        diaries.complete(player, DiaryTask.ArdyMagicGuild)
    }

    private companion object {
        const val MAGIC = 66
        const val WEST_OUTSIDE = 2584
        const val WEST_INSIDE = 2585
        const val EAST_INSIDE = 2596
        const val EAST_OUTSIDE = 2597
        const val MIDDLE = 2590
    }
}

internal object MagicGuildLocs : LocReferences() {
    val door_l = find("magicguild_door_l")
    val door_r = find("magicguild_door_r")
}
