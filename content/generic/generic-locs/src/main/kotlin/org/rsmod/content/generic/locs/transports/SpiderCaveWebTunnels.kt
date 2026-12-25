package org.rsmod.content.generic.locs.transports

import com.github.michaelbull.logging.InlineLogger
import org.rsmod.api.config.Constants
import org.rsmod.api.config.refs.mesanims
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.map.CoordGrid
import org.rsmod.events.HandlerTier
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Morytania Spider Cave's web tunnels (Wiki "Web tunnel", wiki-cache Web_tunnel.wiki): Squeeze-through. They
 * "separate the Slayer-task only area of the Morytania Spider Cave from the non-task area"; the Slayer task gate is
 * waived (owner's call), so each lets anyone through. One handler for the tunnels' shown forms (multilocs on varbit
 * tobquest_in_instanced_cave, 0 outside A Night at the Theatre), by where the tunnel stands ([LANDINGS]).
 *
 * Each tunnel is two locs side by side (the cache map: 3678/3681,9819; 3690/3693,9836; 3677,9843/9846), one end each
 * way. Lands: the first walkable tile past the pair (Authored, read off the static map; SpiderCaveWebTunnelsTest lands on each).
 *
 * The one closest to the cave entrance (3683,9801): the Wiki's line, "Hmm there's too many webs in this tunnel, I
 * think only a spider could get through this one!". Wearing aranea boots the game lets the player into the amulet of
 * rancour's maze, which isn't built (rsmod-backlog#1483): the line is all for now. Araxxor's own tunnel (3655,9814)
 * shows the same Squeeze-through form (the cache: araxxor_boss_tunnel_multi, like the maze tunnel's
 * araxxor_cave_outer_tunnel_multi, shows araxxor_cave_outer_tunnel_op at tobquest_in_instanced_cave 0), but it is his
 * boss arena's way in, not a tunnel of these: his spec (bosses specs/araxxor.toml) places its own Squeeze-through form,
 * araxxor_boss_tunnel_op, as a stand-in, and his arena takes that one into his chamber. It has no landing here, so if
 * the cave's form is ever shown there (no stand-in) a click on it moves nobody and gets the game's default line
 * (logged), never a squeeze to a wrong tile.
 */
class SpiderCaveWebTunnels : PluginScript() {
    // Above GenericObstacles (SKILL), which binds every Squeeze-through by label: by tier, not by load order.
    override val tier: HandlerTier = HandlerTier.FEATURE

    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        onOpLoc1(WebTunnelLocs.tunnel) { squeeze(it.loc) }
        onOpLoc1(WebTunnelLocs.tunnel_2) { squeeze(it.loc) }
        onOpLoc1(WebTunnelLocs.tunnel_3) { squeeze(it.loc) }
    }

    private suspend fun ProtectedAccess.squeeze(loc: BoundLocInfo) {
        if (loc.coords == MAZE_TUNNEL) {
            chatPlayer(mesanims.confused, MAZE_LINE)
            return
        }
        val land = LANDINGS[loc.coords]
        if (land == null) {
            // Araxxor's tunnel shown as the cave's form (his arena takes the stand-in, araxxor_boss_tunnel_op): the default line.
            logger.warn { "web tunnel at ${loc.coords}: no landing" }
            mes(Constants.dm_default)
            return
        }
        delay(SQUEEZE_TICKS)
        telejump(land)
    }

    companion object {
        /** Authored: the squeeze's length (the generated rows' 2 for the cave entrance). */
        const val SQUEEZE_TICKS = 2
        val MAZE_TUNNEL = CoordGrid(3683, 9801, 0)
        const val MAZE_LINE = "Hmm there's too many webs in this tunnel, I think only a spider could get through this one!"

        /** Each tunnel end (where the loc stands) and where squeezing through it lands. */
        val LANDINGS: Map<CoordGrid, CoordGrid> =
            mapOf(
                CoordGrid(3678, 9819, 0) to CoordGrid(3684, 9820, 0),
                CoordGrid(3681, 9819, 0) to CoordGrid(3677, 9820, 0),
                CoordGrid(3690, 9836, 0) to CoordGrid(3696, 9837, 0),
                CoordGrid(3693, 9836, 0) to CoordGrid(3689, 9837, 0),
                CoordGrid(3677, 9843, 0) to CoordGrid(3678, 9849, 0),
                CoordGrid(3677, 9846, 0) to CoordGrid(3678, 9842, 0),
            )

        /** The other end of each tunnel (the loc beside it). */
        val OTHER_END: Map<CoordGrid, CoordGrid> =
            mapOf(
                CoordGrid(3678, 9819, 0) to CoordGrid(3681, 9819, 0),
                CoordGrid(3681, 9819, 0) to CoordGrid(3678, 9819, 0),
                CoordGrid(3690, 9836, 0) to CoordGrid(3693, 9836, 0),
                CoordGrid(3693, 9836, 0) to CoordGrid(3690, 9836, 0),
                CoordGrid(3677, 9843, 0) to CoordGrid(3677, 9846, 0),
                CoordGrid(3677, 9846, 0) to CoordGrid(3677, 9843, 0),
            )
    }
}

internal object WebTunnelLocs : LocReferences() {
    val tunnel = find("araxxor_cave_outer_tunnel_op")
    val tunnel_2 = find("araxxor_cave_outer_tunnel_op_2")
    val tunnel_3 = find("araxxor_cave_outer_tunnel_op_3")
}
