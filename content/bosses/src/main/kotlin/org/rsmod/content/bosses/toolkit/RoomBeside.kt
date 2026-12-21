package org.rsmod.content.bosses.toolkit

import jakarta.inject.Inject
import org.rsmod.api.route.RayCastValidator
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Where an npc of any size can appear next to a player: every tile it covers is free, none is the player's, and
 * from none of them is there a wall before the player. An npc in a wall, or on top of a player who stands still, can't
 * attack.
 */
public class RoomBeside @Inject constructor(private val collision: CollisionFlagMap, private val lines: RayCastValidator) {
    /** The south-west tile for an npc of [size] beside [player], the east side first, or null when there is no room. */
    public fun find(player: CoordGrid, size: Int): CoordGrid? {
        val along = (0 downTo 1 - size)
        val sides =
            along.map { player.translate(1, it) } +
                along.map { player.translate(-size, it) } +
                along.map { player.translate(it, 1) } +
                along.map { player.translate(it, -size) }
        return sides.firstOrNull { at -> covered(at, size).all { isFree(it) && lines.hasLineOfWalk(it, player) } }
    }

    /**
     * The same with [gap] tiles between the player and his nearest tile (1 = beside them), north of them if there is
     * room, else the place nearest to that; with no room at that distance, nearer. Null when there is none at all.
     */
    public fun across(player: CoordGrid, size: Int, gap: Int): CoordGrid? =
        (gap downTo 1).firstNotNullOfOrNull { tiles ->
            val offsets = (1 - size - tiles..tiles)
            offsets
                .flatMap { dx -> offsets.map { dz -> dx to dz } }
                .filter { (dx, dz) -> maxOf(dx, 1 - size - dx, dz, 1 - size - dz) == tiles }
                .map { (dx, dz) -> player.translate(dx, dz) }
                .sortedBy { it.chebyshevDistance(player.translate(0, tiles)) }
                .firstOrNull { at -> covered(at, size).all { isFree(it) && lines.hasLineOfWalk(it, player) } }
        }

    /** The free tile beside an npc of [size] at [npc] for a player who comes from [from], the nearest first, or null. */
    public fun nextTo(npc: CoordGrid, size: Int, from: CoordGrid): CoordGrid? {
        val its = covered(npc, size)
        return around(npc, size, from).firstOrNull { tile ->
            isFree(tile) && its.any { it.chebyshevDistance(tile) == 1 && lines.hasLineOfWalk(tile, it) }
        }
    }

    private fun covered(at: CoordGrid, size: Int): List<CoordGrid> =
        (0 until size).flatMap { dx -> (0 until size).map { dz -> at.translate(dx, dz) } }

    private fun isFree(tile: CoordGrid): Boolean = collision[tile.x, tile.z, tile.level] and TAKEN == 0

    public companion object {
        /** The tiles in melee reach of an npc of [size] at [npc] (its south-west tile), nearest to [from] first. */
        public fun around(npc: CoordGrid, size: Int, from: CoordGrid): List<CoordGrid> =
            (0 until size)
                .flatMap { listOf(npc.translate(-1, it), npc.translate(size, it), npc.translate(it, -1), npc.translate(it, size)) }
                .sortedBy { it.chebyshevDistance(from) }

        private const val TAKEN =
            CollisionFlag.BLOCK_WALK or CollisionFlag.LOC or CollisionFlag.BLOCK_NPCS or CollisionFlag.BLOCK_PLAYERS
    }
}
