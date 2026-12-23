package org.rsmod.content.generic.locs.transports

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid

/**
 * The Morytania Spider Cave's web tunnels (SpiderCaveWebTunnels), as placed by the cache map (the multiloc, its
 * Squeeze-through form shown outside A Night at the Theatre): each end of a tunnel lands past the other; the tunnel
 * nearest the entrance (the rancour (s) maze, not built) leaves the player where they are.
 */
class SpiderCaveWebTunnelsTest {
    @Test
    fun GameTestState.`each web tunnel end squeezes through to its landing`() =
        runGameTest(SpiderCaveWebTunnels::class) {
            // The two east-west tunnels (3 wide at angle 0, as placed); the north-south one's angle is the map's, so
            // AraxxorRouteTest walks it on the real map.
            for ((end, land) in SpiderCaveWebTunnels.LANDINGS.filterKeys { it.z == 9819 || it.z == 9836 }) {
                val other = checkNotNull(SpiderCaveWebTunnels.OTHER_END[end])
                val from = checkNotNull(SpiderCaveWebTunnels.LANDINGS[other])
                allocZoneCollision(end)
                allocZoneCollision(land)
                val tunnel = placeMapLoc(end, multi(end), LocShape.CentrepieceStraight, LocAngle.West)
                player.placeAt(from)
                advance(ticks = 1)
                player.opLoc1(tunnel)
                advanceUntil({ player.coords == land }, timeoutTicks = OP_TICKS) {
                    "the web tunnel at $end (from $from) didn't land on $land: at ${player.coords}"
                }
            }
        }

    @Test
    fun GameTestState.`the tunnel nearest the entrance lets nobody through`() =
        runGameTest(SpiderCaveWebTunnels::class) {
            val at = SpiderCaveWebTunnels.MAZE_TUNNEL
            allocZoneCollision(at)
            val tunnel = placeMapLoc(at, multi(at), LocShape.CentrepieceStraight, LocAngle.West)
            val start = at.translate(-1, 1)
            player.placeAt(start)
            advance(ticks = 1)
            player.opLoc1(tunnel)
            advance(ticks = OP_TICKS)
            check(player.coords == start) { "squeezed through the maze tunnel: at ${player.coords}" }
        }

    /** The multiloc the cache map places at [at]: _2 at the east ends, else the first. */
    private fun GameTestScope.multi(at: CoordGrid) =
        findLocTypes { it.internalName == MULTIS.getOrDefault(at, "araxxor_cave_outer_tunnel_multi") }.first()

    private companion object {
        const val OP_TICKS = 8
        val MULTIS =
            mapOf(
                CoordGrid(3681, 9819, 0) to "araxxor_cave_outer_tunnel_multi_2",
                CoordGrid(3693, 9836, 0) to "araxxor_cave_outer_tunnel_multi_2",
            )
    }
}
