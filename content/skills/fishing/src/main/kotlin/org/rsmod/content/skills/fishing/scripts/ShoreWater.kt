package org.rsmod.content.skills.fishing.scripts

import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.StepValidator
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Ryan's rule for every fishing spot tile (spawn and relocation): the tile is WATER (a full
 * water-textured map tile per [SpotWaterTable]; collision alone can't tell water from a blocked
 * bank. Outside the table, e.g. cave pools: walk-blocked by the terrain, not by a loc) and at least one
 * cardinal neighbour is LAND a player can actually reach: walkable and walk-connected to open
 * ground (a flood of player steps from it leaves [OPEN_RADIUS] or passes [OPEN_TILES] tiles), not
 * a walkable pocket cut off by the river or a fence.
 */
public class ShoreWater(
    private val collision: CollisionFlagMap,
    private val table: SpotWaterTable = SpotWaterTable.default,
) {
    private val steps = StepValidator(collision)

    /** Reach results per land tile (packed), shared by every spot that touches it. */
    private val reach = HashMap<Long, Boolean>()

    public fun isWater(tile: CoordGrid): Boolean {
        if (!collision.isZoneAllocated(tile.x, tile.z, tile.level)) {
            return false
        }
        val flags = collision[tile.x, tile.z, tile.level]
        if (table.covers(tile)) {
            // Water under a pier, reeds or a rock still carries the loc flag: the map decides.
            return table.isWater(tile) && flags and (CollisionFlag.BLOCK_WALK or CollisionFlag.LOC) != 0
        }
        return flags and CollisionFlag.BLOCK_WALK != 0 && flags and CollisionFlag.LOC == 0
    }

    public fun isWalkable(x: Int, z: Int, level: Int): Boolean =
        collision.isZoneAllocated(x, z, level) && collision[x, z, level] and LAND_BLOCKED == 0

    /** The cardinal neighbours of [tile] a player can reach and fish from. */
    public fun reachableShore(tile: CoordGrid): List<CoordGrid> =
        CARDINALS.map { (dx, dz) -> tile.translate(dx, dz) }.filter { isReachable(it) }

    /** [tile] is water with a reachable cardinal shore tile: a valid fishing spot tile. */
    public fun isValidSpot(tile: CoordGrid): Boolean = isWater(tile) && reachableShore(tile).isNotEmpty()

    /** Every valid spot tile within [radius] of [origin], [origin] excluded. */
    public fun pool(origin: CoordGrid, radius: Int): List<CoordGrid> {
        val out = ArrayList<CoordGrid>()
        for (dx in -radius..radius) {
            for (dz in -radius..radius) {
                if (dx == 0 && dz == 0) continue
                val tile = origin.translate(dx, dz)
                if (isValidSpot(tile)) out += tile
            }
        }
        return out
    }

    public fun isReachable(land: CoordGrid): Boolean {
        if (!isWalkable(land.x, land.z, land.level)) return false
        return reach.getOrPut(pack(land.x, land.z, land.level)) { floodsOpen(land) }
    }

    private fun floodsOpen(start: CoordGrid): Boolean {
        val level = start.level
        val first = pack(start.x, start.z, level)
        val visited = hashSetOf(first)
        val queue = ArrayDeque<Long>().apply { add(first) }
        while (queue.isNotEmpty()) {
            val tile = queue.removeFirst()
            val tx = ((tile shr 16) and 0xFFFF).toInt()
            val tz = (tile and 0xFFFF).toInt()
            if (kotlin.math.abs(tx - start.x) > OPEN_RADIUS || kotlin.math.abs(tz - start.z) > OPEN_RADIUS) return true
            if (visited.size >= OPEN_TILES) return true
            for ((dx, dz) in CARDINALS) {
                val nx = tx + dx
                val nz = tz + dz
                val next = pack(nx, nz, level)
                if (next in visited || !collision.isZoneAllocated(nx, nz, level)) continue
                if (!steps.canTravel(level, tx, tz, dx, dz, extraFlag = CollisionFlag.BLOCK_PLAYERS)) continue
                visited += next
                queue.addLast(next)
            }
        }
        return false
    }

    private fun pack(x: Int, z: Int, level: Int): Long = (level.toLong() shl 32) or (x.toLong() shl 16) or z.toLong()

    public companion object {
        /** A flood leaving this box around the start tile reached open ground. */
        public const val OPEN_RADIUS: Int = 24

        /** ...or covering this many tiles (NpcReachSweepTest's enclosure size). */
        public const val OPEN_TILES: Int = 80

        public const val LAND_BLOCKED: Int =
            CollisionFlag.LOC or CollisionFlag.BLOCK_WALK or CollisionFlag.GROUND_DECOR or CollisionFlag.BLOCK_PLAYERS

        public val CARDINALS: List<Pair<Int, Int>> = listOf(0 to 1, 0 to -1, 1 to 0, -1 to 0)
    }
}
