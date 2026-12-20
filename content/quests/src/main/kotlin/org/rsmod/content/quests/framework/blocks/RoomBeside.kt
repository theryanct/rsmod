package org.rsmod.content.quests.framework.blocks

import jakarta.inject.Inject
import org.rsmod.api.route.RayCastValidator
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Where an npc larger than one tile can appear next to a player: every tile it covers is free, none is the player's, and
 * nothing stands between the two. An npc on top of a player doesn't attack for as long as the player stands still.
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
        return sides.firstOrNull { at -> isFree(at, size) && lines.hasLineOfWalk(at, player) }
    }

    private fun isFree(at: CoordGrid, size: Int): Boolean =
        (0 until size).all { dx -> (0 until size).all { dz -> collision[at.x + dx, at.z + dz, at.level] and TAKEN == 0 } }

    private companion object {
        const val TAKEN =
            CollisionFlag.BLOCK_WALK or CollisionFlag.LOC or CollisionFlag.BLOCK_NPCS or CollisionFlag.BLOCK_PLAYERS
    }
}
