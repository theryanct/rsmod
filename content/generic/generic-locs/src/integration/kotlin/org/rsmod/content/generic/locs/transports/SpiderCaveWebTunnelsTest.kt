package org.rsmod.content.generic.locs.transports

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * The Morytania Spider Cave's web tunnels (SpiderCaveWebTunnels), each placed as the cache map places it (the
 * multiloc, its angle and shape, read from the booted server's real map; its Squeeze-through form is shown outside A
 * Night at the Theatre): each end of a tunnel lands past the other; the tunnel nearest the entrance (the rancour (s)
 * maze, not built) leaves the player where they are.
 */
@Execution(ExecutionMode.SAME_THREAD)
class SpiderCaveWebTunnelsTest {
    @Test
    fun GameTestState.`each web tunnel end squeezes through to its landing`() {
        val placed = realPlacements(SpiderCaveWebTunnels.LANDINGS.keys)
        runGameTest(SpiderCaveWebTunnels::class) {
            for ((end, land) in SpiderCaveWebTunnels.LANDINGS) {
                val other = checkNotNull(SpiderCaveWebTunnels.OTHER_END[end])
                val from = checkNotNull(SpiderCaveWebTunnels.LANDINGS[other])
                val real = placed.getValue(end)
                allocZoneCollision(end)
                allocZoneCollision(land)
                allocZoneCollision(from)
                val type = checkNotNull(cacheTypes.locs[real.id]) { "no loc type ${real.id}" }
                val tunnel = placeMapLoc(end, type, real.shape, real.angle)
                player.placeAt(from)
                advance(ticks = 1)
                player.opLoc1(tunnel)
                advanceUntil({ player.coords == land }, timeoutTicks = OP_TICKS) {
                    "the web tunnel at $end (${real.id}, ${real.shape}, ${real.angle}, from $from) didn't land on $land: at ${player.coords}"
                }
            }
        }
    }

    @Test
    fun GameTestState.`the tunnel nearest the entrance lets nobody through`() {
        val at = SpiderCaveWebTunnels.MAZE_TUNNEL
        val real = realPlacements(setOf(at)).getValue(at)
        runGameTest(SpiderCaveWebTunnels::class) {
            allocZoneCollision(at)
            val type = checkNotNull(cacheTypes.locs[real.id]) { "no loc type ${real.id}" }
            val tunnel = placeMapLoc(at, type, real.shape, real.angle)
            val start = at.translate(-1, 1)
            player.placeAt(start)
            advance(ticks = 1)
            player.opLoc1(tunnel)
            advance(ticks = OP_TICKS)
            check(player.coords == start) { "squeezed through the maze tunnel: at ${player.coords}" }
        }
    }

    private data class Placed(val id: Int, val shape: LocShape, val angle: LocAngle)

    /** The loc the cache map places at each of [tiles]: a multiloc or a loc with an option, its shape and angle. */
    private fun GameTestState.realPlacements(tiles: Set<CoordGrid>): Map<CoordGrid, Placed> {
        val found = HashMap<CoordGrid, Placed>()
        runAdvancedGameTest { advanced ->
            val registry = advanced.readOnly.locRegistry
            for (at in tiles) {
                val here = registry.findAll(ZoneKey.from(at)).filter { it.coords == at }.toList()
                val loc =
                    here.firstOrNull { cacheTypes.locs[it.id]?.let { t -> t.multiLoc.isNotEmpty() || t.op.any { o -> o != null } } == true }
                        ?: error("no loc at $at on the real map: ${here.map { it.id }}")
                found[at] = Placed(loc.id, LocShape[loc.shapeId], LocAngle[loc.angleId])
            }
        }
        return found
    }

    private companion object {
        const val OP_TICKS = 8
    }
}
