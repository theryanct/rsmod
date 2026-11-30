package org.rsmod.api.game.process.npc.mode

import jakarta.inject.Inject
import org.rsmod.api.route.RouteFactory
import org.rsmod.api.route.StepFactory
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.map.collision.isZoneValid
import org.rsmod.game.movement.MoveSpeed
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.collision.CollisionStrategy

/**
 * OSRS follower movement (pets, quest companions, thralls): the npc walks to the tile its player
 * just left ([Player.followCoord], the same trailing tile player-follow uses), or the nearest open
 * tile next to the player when that one is blocked, pathing around obstacles. It never targets the
 * player's own tile. When it is more than [VALID_DISTANCE] tiles away or on another plane (the
 * player teleported or took stairs), it teleports next to the player.
 *
 * Previously this teleported onto `target.coords` (the player's own tile) and chased with a
 * [org.rsmod.game.movement.RouteRequestPathingEntity], whose naive single-tile destination has no
 * pathfinding: blocked, the npc stayed put on the player's square.
 */
public class NpcPlayerFollowModeProcessor
@Inject
constructor(
    private val playerList: PlayerList,
    private val collision: CollisionFlagMap,
    private val stepFactory: StepFactory,
    private val routeFactory: RouteFactory,
) {
    public fun process(npc: Npc) {
        val following = npc.facingTarget(playerList)
        if (following == null) {
            npc.resetMode()
        } else if (!npc.inValidDistance(following)) {
            npc.teleportTo(following)
        } else {
            npc.followTarget(following)
        }
    }

    /**
     * The equipment tab's "Call follower" (OSRS Wiki "Call follower"): [npc] appears on the open
     * tile next to [target] it would follow to (the trailing tile, else the nearest open
     * neighbour), never on [target]'s own tile. False when every neighbour is blocked.
     */
    public fun callTo(npc: Npc, target: Player): Boolean {
        val dest = npc.followTile(target) ?: return false
        npc.routeDestination.clear()
        if (npc.coords != dest) npc.teleport(collision, dest)
        return true
    }

    /**
     * Wiki: a call only works when the follower is 5 or more tiles away or an unwalkable tile is
     * in its way (a fence, a cliff); else "Your follower is already close enough." Another plane
     * also counts as away.
     */
    public fun needsCall(npc: Npc, target: Player): Boolean {
        if (npc.coords.level != target.coords.level) return true
        if (npc.coords.chebyshevDistance(target.coords) >= CALL_DISTANCE) return true
        val dest = npc.followTile(target) ?: return false
        if (npc.coords == dest) return false
        val strategy = npc.collisionStrategy ?: CollisionStrategy.Normal
        val route = routeFactory.create(npc.avatar, dest, strategy)
        return route.failed || route.alternative
    }

    private fun Npc.inValidDistance(target: Player): Boolean =
        coords.level == target.coords.level && isWithinDistance(target, VALID_DISTANCE)

    private fun Npc.teleportTo(target: Player) {
        // Every neighbour blocked: land on the player rather than strand the follower.
        val dest = followTile(target) ?: target.coords
        teleport(collision, dest)
    }

    private fun Npc.followTarget(target: Player) {
        val strategy = collisionStrategy ?: return
        val dest = followTile(target) ?: return
        if (coords == dest) {
            routeDestination.clear()
            return
        }
        // Keep the current route while it still leads to the same tile.
        if (routeDestination.isNotEmpty() && routeDestination.lastOrNull() == dest) {
            moveSpeed = speedTowards(dest)
            return
        }
        val route = routeFactory.create(avatar, dest, strategy)
        routeDestination.clear()
        if (route.isEmpty()) {
            routeDestination.add(dest)
        } else {
            for (waypoint in route) {
                routeDestination.add(CoordGrid(waypoint.x, waypoint.z, coords.level))
            }
        }
        moveSpeed = speedTowards(dest)
    }

    /** Runs to catch up when more than a step behind (the player ran), else walks. */
    private fun Npc.speedTowards(dest: CoordGrid): MoveSpeed =
        if (coords.chebyshevDistance(dest) > 1) MoveSpeed.Run else MoveSpeed.Walk

    /**
     * The tile the follower should stand on: the player's trailing tile when it can be stood on and
     * stepped to from the player's square, else the npc's own tile when it already is such a tile,
     * else the open neighbour of the player closest to the npc. Null when every neighbour is
     * blocked (the follower then stays where it is).
     */
    private fun Npc.followTile(target: Player): CoordGrid? {
        val center = target.coords
        val trailing = target.followCoord
        if (isStandable(center, trailing)) return trailing
        if (isStandable(center, coords)) return coords
        return NEIGHBOURS.map { (dx, dz) -> center.translate(dx, dz) }
            .filter { isStandable(center, it) }
            .minByOrNull { it.chebyshevDistance(coords) * 2 + if (it.x != center.x && it.z != center.z) 1 else 0 }
    }

    /** [tile] is next to [center] (not on it), same plane, and steppable from [center]. */
    private fun Npc.isStandable(center: CoordGrid, tile: CoordGrid): Boolean {
        if (tile == CoordGrid.NULL || tile == center) return false
        if (tile.level != center.level || tile.chebyshevDistance(center) != 1) return false
        if (!collision.isZoneValid(tile)) return false
        val strategy = collisionStrategy ?: CollisionStrategy.Normal
        return stepFactory.validated(center, tile, size = 1, extraFlag = 0, collision = strategy) == tile
    }

    public companion object {
        /** Followers further than this (Chebyshev) teleport next to their player. */
        public const val VALID_DISTANCE: Int = 10

        /** Wiki "Call follower": followers this many tiles away (Chebyshev) or more can be called. */
        public const val CALL_DISTANCE: Int = 5

        private val NEIGHBOURS =
            listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1, -1 to -1, -1 to 1, 1 to -1, 1 to 1)
    }
}
