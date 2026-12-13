package org.rsmod.content.travel.obelisks

import jakarta.inject.Inject
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.map.collision.isZoneValid
import org.rsmod.game.queue.WorldQueueList
import org.rsmod.game.type.loc.LocType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The six Wilderness obelisks' "Activate" (OSRS Wiki "Wilderness Obelisk").
 *
 * Sourced:
 * - Layout (Wiki): "a 5x5 area with four obelisks to the corners and a 3x3 grid in the centre";
 *   the cache map places each site's four corner locs at its centre +-2 on both axes, and Shortest
 *   Path's `wilderness_obelisks.tsv` lists the same 3x3 per obelisk and its centre as the landing.
 * - Activate (Wiki): "touch one of the obelisks, then stand in the 3x3 grid in the centre to
 *   teleport after a short delay. This will teleport everyone in the 3x3 grid regardless if they
 *   activated it or not, following rules set by the first player who activated it." The touching
 *   player does not need to stand in the grid; the destination is rolled when they touch it (the
 *   first player's rules), and the glowing obelisk (14825) has no ops, so nobody re-activates it.
 * - Destination (Wiki): "completely random, and players may even be teleported to the same
 *   location"; Changes (25 February 2016): "left-click travel will take players to a random
 *   destination"; Wilderness Diary: "instead of being teleported to a random obelisk". So the roll
 *   is over all six, the origin included.
 * - The activated look (Wiki infobox, cache): the four corners swap to `wilderness_portal_stone_glowing`
 *   (14825, whose loc anim is `wilderness_portal_stone_glow`) and revert after the teleport.
 * - Arrival message (Wiki): "Ancient magic teleports you somewhere in the Wilderness!"
 *
 * Unsourced (tagged):
 * - [DELAY]: the Wiki only says "a short delay". The one cache timing is the glow seq
 *   `wilderness_portal_stone_glow` (3944): 22 frames, 223 client cycles = 4.46 s = 7.43 ticks.
 *   Rounding that up to 8 ticks (one full glow) is unsourced.
 * - Landing offset: the Wiki and Shortest Path give only the destination centre; each player
 *   keeping their tile offset inside the 3x3 is unsourced.
 *
 * Not built:
 * - Activate on the level 44 (14826) and level 19 (14830) obelisks: their map squares (11836,
 *   16195; 12857) are outside the C1 built area today, and a type bind there would add their
 *   unbound op2/op3 as new C1 rows. They are still destinations. Binding them waits on a decision.
 * - "Teleport to Destination" / "Set Destination" (Hard Wilderness Diary): the cache has no obelisk
 *   destination interface to pick the favourite in, so both ops stay unbound.
 * - Tele Block (Wiki: tele-blocked players are not teleported): the server has no tele-block state.
 */
class WildernessObelisks
@Inject
constructor(
    private val players: PlayerList,
    private val locRepo: LocRepository,
    private val worldQueues: WorldQueueList,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onOpLoc1(ObeliskLocs.level_27) { activate(it.loc, ObeliskLocs.level_27) }
        onOpLoc1(ObeliskLocs.level_35) { activate(it.loc, ObeliskLocs.level_35) }
        onOpLoc1(ObeliskLocs.level_13) { activate(it.loc, ObeliskLocs.level_13) }
        onOpLoc1(ObeliskLocs.level_50) { activate(it.loc, ObeliskLocs.level_50) }
    }

    private fun ProtectedAccess.activate(touched: BoundLocInfo, type: LocType) {
        val corners = corners(touched.coords, type) ?: return
        val centre = corners.centre
        val dest = SITES[random.of(SITES.size)]
        for (corner in corners.locs) locRepo.change(corner, ObeliskLocs.glowing, DELAY)
        worldQueues.add(DELAY) { teleport(centre, dest) }
    }

    private class Corners(val centre: CoordGrid, val locs: List<LocInfo>)

    /** The site [touched] is a corner of: the centre 2 tiles diagonal from it with all four corners. */
    private fun corners(touched: CoordGrid, type: LocType): Corners? {
        for (dx in intArrayOf(-2, 2)) {
            for (dz in intArrayOf(-2, 2)) {
                val centre = touched.translate(dx, dz)
                val locs = CORNER_OFFSETS.mapNotNull { (cx, cz) -> locRepo.findExact(centre.translate(cx, cz), type) }
                if (locs.size == CORNER_OFFSETS.size) return Corners(centre, locs)
            }
        }
        return null
    }

    /** Everyone in [centre]'s 3x3 lands on the same tile of [dest]'s 3x3. */
    private fun teleport(centre: CoordGrid, dest: CoordGrid) {
        val inGrid =
            players.filter { it.coords.level == centre.level && it.coords.chebyshevDistance(centre) <= 1 }
        for (player in inGrid) {
            val landing = dest.translate(player.coords.x - centre.x, player.coords.z - centre.z)
            if (!collision.isZoneValid(landing)) continue
            PathingEntityCommon.telejump(player, collision, landing)
            player.mes("Ancient magic teleports you somewhere in the Wilderness!")
        }
    }

    internal companion object {
        /** Unsourced: the glow seq's 7.43 ticks rounded up (see the class KDoc). */
        const val DELAY: Int = 8

        private val CORNER_OFFSETS = listOf(-2 to -2, -2 to 2, 2 to -2, 2 to 2)

        /** The six centres (Wiki "Wilderness Obelisk" locations; Shortest Path destinations). */
        val SITES: List<CoordGrid> =
            listOf(
                CoordGrid(3156, 3620, 0), // Level 13
                CoordGrid(3227, 3667, 0), // Level 18-19
                CoordGrid(3035, 3732, 0), // Level 27
                CoordGrid(3106, 3794, 0), // Level 35
                CoordGrid(2980, 3866, 0), // Level 44
                CoordGrid(3307, 3916, 0), // Level 50
            )
    }
}

/** The obelisk at each site (cache map placements; Shortest Path `wilderness_obelisks.tsv`). */
internal object ObeliskLocs : LocReferences() {
    val glowing = find("wilderness_portal_stone_glowing")
    val level_27 = find("wilderness_portal_stone_1")
    val level_35 = find("wilderness_portal_stone_2")
    val level_13 = find("wilderness_portal_stone_3")
    val level_50 = find("wilderness_portal_stone_5")
}
