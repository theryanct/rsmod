package org.rsmod.content.travel.obelisks

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.varp.VarpReferences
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
 * The six Wilderness obelisks (OSRS Wiki "Wilderness Obelisk").
 *
 * Sourced:
 * - Layout (Wiki): "a 5x5 area with four obelisks to the corners and a 3x3 grid in the centre";
 *   the cache map places each site's four corner locs at its centre +-2 on both axes, and Shortest
 *   Path's `wilderness_obelisks.tsv` lists the same 3x3 per obelisk and its centre as the landing.
 * - Activate (Wiki): "touch one of the obelisks, then stand in the 3x3 grid in the centre to
 *   teleport after a short delay. This will teleport everyone in the 3x3 grid regardless if they
 *   activated it or not, following rules set by the first player who activated it." The touching
 *   player does not need to stand in the grid; the destination is fixed when they touch it (the
 *   first player's rules), and the glowing obelisk (14825) has no ops, so nobody re-activates it.
 * - Destination (Wiki): "completely random, and players may even be teleported to the same
 *   location"; Changes (25 February 2016): "left-click travel will take players to a random
 *   destination"; Wilderness Diary: "instead of being teleported to a random obelisk". So the roll
 *   is over all six, the origin included.
 * - Set Destination / Teleport to Destination (Wiki): "After collecting the rewards from the Hard
 *   Wilderness Diary ... right-click the obelisk for "Set Destination" and then pick the obelisk
 *   they wish to teleport to in the subsequent interface. Then ... right-click for the "Teleport to
 *   Destination" option". The pick is the "Select Obelisk destination" scroll menu (the menu
 *   interface, 187) with the six levels and no Cancel, as the POH obelisk (PohFurniture) shows it;
 *   the labels are Shortest Path's display names. The gate is the Hard tier's reward-claimed flag.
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
 * - Set / Teleport to Destination without the Hard reward, and Teleport to Destination with no
 *   favourite set: no Wiki text, so nothing happens and no message is sent.
 * - The favourite lives in a server varp ([ObeliskVarps.destination]); the cache has none for it,
 *   and whether OSRS shares it with the POH obelisk is unsourced (it is kept separate here).
 *
 * Scoped out:
 * - The copy of the level 44 obelisk (14826) at 4091,4312 (square 16195): its centre is not one of
 *   the Wiki's six obelisk locations, so its ops do nothing and log a warning.
 *
 * Not built:
 * - Tele Block (Wiki: tele-blocked players are not teleported): the server has no tele-block state.
 */
class WildernessObelisks
@Inject
constructor(
    private val players: PlayerList,
    private val locRepo: LocRepository,
    private val worldQueues: WorldQueueList,
    private val collision: CollisionFlagMap,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        bind(ObeliskLocs.level_44)
        bind(ObeliskLocs.level_27)
        bind(ObeliskLocs.level_35)
        bind(ObeliskLocs.level_13)
        bind(ObeliskLocs.level_19)
        bind(ObeliskLocs.level_50)
    }

    private fun ScriptContext.bind(type: LocType) {
        onOpLoc1(type) {
            val corners = site(it.loc, type) ?: return@onOpLoc1
            activate(corners, SITES[random.of(SITES.size)])
        }
        onOpLoc2(type) {
            val corners = site(it.loc, type) ?: return@onOpLoc2
            teleportToDestination(corners)
        }
        onOpLoc3(type) {
            site(it.loc, type) ?: return@onOpLoc3
            setDestination()
        }
    }

    /** [touched]'s Wiki site, or null (logged) for a placement that is not one of [SITES]. */
    private fun site(touched: BoundLocInfo, type: LocType): Corners? {
        val corners = corners(touched.coords, type)
        if (corners == null) {
            logger.warn { "Wilderness obelisk ${touched.coords} (loc ${type.id}) is not a corner of a Wiki site: ops ignored." }
        }
        return corners
    }

    private fun activate(corners: Corners, dest: CoordGrid) {
        val centre = corners.centre
        for (corner in corners.locs) locRepo.change(corner, ObeliskLocs.glowing, DELAY)
        worldQueues.add(DELAY) { teleport(centre, dest) }
    }

    private fun ProtectedAccess.teleportToDestination(corners: Corners) {
        if (!hardRewardClaimed()) return // Unsourced: no Wiki refusal text.
        val chosen = vars[ObeliskVarps.destination]
        if (chosen !in 1..SITES.size) return // Unsourced: no Wiki text for an unset favourite.
        activate(corners, SITES[chosen - 1])
    }

    private suspend fun ProtectedAccess.setDestination() {
        if (!hardRewardClaimed()) return // Unsourced: no Wiki refusal text.
        val picked = menu("Select Obelisk destination", hotkeys = true, choices = SITE_NAMES)
        if (picked !in SITES.indices) return
        VarPlayerIntMapSetter.set(player, ObeliskVarps.destination, picked + 1)
    }

    private fun ProtectedAccess.hardRewardClaimed(): Boolean =
        diaries.claimed(player, DiaryRegion.Wilderness, DiaryTier.Hard)

    private class Corners(val centre: CoordGrid, val locs: List<LocInfo>)

    /**
     * The Wiki site [touched] is a corner of: the centre 2 tiles diagonal from it with all four
     * corners, if that centre is one of [SITES] (the 16195 copy is not).
     */
    private fun corners(touched: CoordGrid, type: LocType): Corners? {
        for (dx in intArrayOf(-2, 2)) {
            for (dz in intArrayOf(-2, 2)) {
                val centre = touched.translate(dx, dz)
                if (centre !in SITES) continue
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
            if (!collision.isZoneValid(landing)) {
                logger.warn { "Wilderness obelisk: no map zone at $landing, ${player.username} not teleported." }
                continue
            }
            PathingEntityCommon.telejump(player, collision, landing)
            player.mes("Ancient magic teleports you somewhere in the Wilderness!")
        }
    }

    internal companion object {
        private val logger = InlineLogger()

        /** Unsourced: the glow seq's 7.43 ticks rounded up (see the class KDoc). */
        const val DELAY: Int = 8

        private val CORNER_OFFSETS = listOf(-2 to -2, -2 to 2, 2 to -2, 2 to 2)

        /** The six centres (Wiki "Wilderness Obelisk" locations; Shortest Path destinations). */
        val SITES: List<CoordGrid> =
            listOf(
                CoordGrid(3156, 3620, 0),
                CoordGrid(3227, 3667, 0),
                CoordGrid(3035, 3732, 0),
                CoordGrid(3106, 3794, 0),
                CoordGrid(2980, 3866, 0),
                CoordGrid(3307, 3916, 0),
            )

        /** [SITES]' menu labels (Shortest Path display info; the POH obelisk's menu). */
        val SITE_NAMES: List<String> =
            listOf(
                "Level 13 Wilderness",
                "Level 19 Wilderness",
                "Level 27 Wilderness",
                "Level 35 Wilderness",
                "Level 44 Wilderness",
                "Level 50 Wilderness",
            )
    }
}

/** The obelisk at each site (cache map placements; Shortest Path `wilderness_obelisks.tsv`). */
internal object ObeliskLocs : LocReferences() {
    val glowing = find("wilderness_portal_stone_glowing")
    val level_44 = find("wilderness_portal_stone_0")
    val level_27 = find("wilderness_portal_stone_1")
    val level_35 = find("wilderness_portal_stone_2")
    val level_13 = find("wilderness_portal_stone_3")
    val level_19 = find("wilderness_portal_stone_4")
    val level_50 = find("wilderness_portal_stone_5")
}

/** The Set Destination favourite: [WildernessObelisks.SITES] index + 1, 0 = none. */
internal object ObeliskVarps : VarpReferences() {
    val destination = find("wilderness_obelisk_destination")
}

/** Saved per character. World range: 65840 in varp.sym (free on main and every remote branch). */
internal object ObeliskVarpBuilds : VarpBuilder() {
    init {
        build("wilderness_obelisk_destination")
    }
}
