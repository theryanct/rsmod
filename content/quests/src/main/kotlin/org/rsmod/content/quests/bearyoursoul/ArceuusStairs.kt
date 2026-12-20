package org.rsmod.content.quests.bearyoursoul

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The ornate Arceuus stairs (library, church and houses): each flight is a "lower" loc (3 long)
 * climbing to an "upper" loc (4 long) on the floor above, both 2 wide, rotation = climbing
 * direction (0 north, 1 east, 2 south, 3 west). Pairs in the map (e.g. the church's lower at
 * 1692,3793,0 rot 3 and upper at 1689,3793,1) put the upper 2 tiles ahead (rot 0/1) or 3 tiles
 * ahead (rot 2/3) of the lower's origin, so:
 * - climbing a lower lands one tile past the top of its upper, a floor up;
 * - climbing an upper lands one tile before the foot of its lower, a floor down.
 * One row of a flight can end in the building's wall (the houses at 1679,3783 and 1679,3801): then it's the other row.
 */
class ArceuusStairs
@Inject
constructor(private val locTypes: LocTypeList, private val collision: CollisionFlagMap) : PluginScript() {
    override fun ScriptContext.startup() {
        for (stairs in ArceuusStairLocs.lower) onLocOpLabel(locTypes, stairs, "Climb") { climb(it, up = true) }
        for (stairs in ArceuusStairLocs.upper) onLocOpLabel(locTypes, stairs, "Climb") { climb(it, up = false) }
        onPlayerLogin { leaveOldLanding(player) }
    }

    private suspend fun ProtectedAccess.climb(loc: BoundLocInfo, up: Boolean) {
        arriveDelay()
        val at = loc.coords
        val dest: CoordGrid =
            when (loc.angleId and 3) {
                0 -> if (up) at.translate(0, 6, 1) else at.translate(0, -3, -1)
                1 -> if (up) at.translate(6, 0, 1) else at.translate(-3, 0, -1)
                2 -> if (up) at.translate(0, -4, 1) else at.translate(0, 6, -1)
                else -> if (up) at.translate(-4, 0, 1) else at.translate(6, 0, -1)
            }
        if (dest.level !in 0..3) return
        telejump(dest.orOtherRow(alongX = loc.angleId and 1 == 1))
        delay(1)
    }

    /** This tile, or the flight's other row if this one is solid and that one isn't. */
    private fun CoordGrid.orOtherRow(alongX: Boolean): CoordGrid {
        val other = if (alongX) translateZ(1) else translateX(1)
        return if (isSolid() && !other.isSolid()) other else this
    }

    /** A save from when the stairs could land in the wall: on to the flight's other row. */
    private fun leaveOldLanding(player: Player) {
        val at = player.coords
        if (at in ALONG_X) player.coords = at.orOtherRow(alongX = true)
        if (at in ALONG_Z) player.coords = at.orOtherRow(alongX = false)
    }

    private fun CoordGrid.isSolid(): Boolean =
        collision.isZoneAllocated(x, z, level) && collision[x, z, level] and (CollisionFlag.BLOCK_WALK or CollisionFlag.LOC) != 0

    private companion object {
        /** Where a flight along x (or z) landed one row beside the travel table's tile; only the solid ones matter. */
        val ALONG_X =
            setOf(
                CoordGrid(1678, 3783, 0),
                CoordGrid(1685, 3783, 1),
                CoordGrid(1678, 3801, 0),
                CoordGrid(1685, 3801, 1),
                CoordGrid(1617, 3794, 0),
                CoordGrid(1610, 3794, 1),
                CoordGrid(1617, 3825, 0),
                CoordGrid(1610, 3825, 1),
            )
        val ALONG_Z = setOf(CoordGrid(1643, 3818, 0), CoordGrid(1643, 3825, 1))
    }
}

internal object ArceuusStairLocs : LocReferences() {
    val lower =
        listOf(
            find("archeuus_stairs_lower"),
            find("archeuus_stairs_lower_right"),
            find("archeuus_stairs_lower_left"),
        )
    val upper =
        listOf(
            find("archeuus_stairs_upper"),
            find("archeuus_stairs_upper_right"),
            find("archeuus_stairs_upper_left"),
        )
}
