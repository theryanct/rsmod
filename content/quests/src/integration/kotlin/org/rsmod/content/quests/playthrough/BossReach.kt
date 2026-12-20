package org.rsmod.content.quests.playthrough

import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap

/** Whether a player at [from] can walk up to a [size] by [size] npc at [npc], with the game's own route finder. */
internal fun CollisionFlagMap.walksUpTo(from: CoordGrid, npc: CoordGrid, size: Int): Boolean {
    // -2: next to it, not under it, as RouteFactory asks for a route to an npc.
    val route =
        RouteFinding(this)
            .findRoute(from.level, from.x, from.z, npc.x, npc.z, destWidth = size, destLength = size, locShape = -2)
    return route.success && !route.alternative
}
