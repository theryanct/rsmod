package org.rsmod.content.generic.locs.transports

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Ryan (12-07 22:09, P1): Enter on the Soul Wars portal in Edgeville (`soul_wars_edgeville_portal`,
 * 3082,3473) did nothing, so Nomad's reward shop was out of reach. Edgeville's portal goes to the
 * lobby on the Isle of Souls, and the lobby's portal comes back (`loc_transports_hand.tsv`).
 */
@Execution(ExecutionMode.SAME_THREAD)
class SoulWarsPortalTest {
    @Test
    fun GameTestState.`the Edgeville portal and the lobby portal connect`() =
        runGameTest(TransportFallback::class) {
            enter("soul_wars_edgeville_portal", "Enter", EDGEVILLE_PORTAL, LOBBY)
            enter("soul_wars_leave_soulwars_portal", "Enter", LOBBY_PORTAL, EDGEVILLE)
            enter("soul_wars_leave_soulwars_portal", "Edgeville", LOBBY_PORTAL, EDGEVILLE)
        }

    @Test
    fun GameTestState.`both landings are walkable on the real map`() = runAdvancedGameTest { advanced ->
        val real = advanced.readOnly.collision
        for (tile in listOf(LOBBY, EDGEVILLE)) {
            check(walkable(real, tile)) { "Soul Wars portal landing $tile is blocked or unloaded" }
        }
    }

    private fun GameTestScope.enter(name: String, op: String, at: CoordGrid, expected: CoordGrid) {
        val type = findLocTypes { it.internalName == name }.first()
        val slot = type.op.indexOfFirst { it.equals(op, ignoreCase = true) } + 1
        check(slot in 1..3) { "$name has no '$op' op (ops=${type.op.toList()})" }
        allocZoneCollision(at)
        val loc = placeMapLoc(at, type, LocShape.CentrepieceStraight, LocAngle.West)
        val stand = at.translateX(-1)
        allocZoneCollision(stand)
        player.teleport(stand)
        when (slot) {
            1 -> player.opLoc1(loc)
            2 -> player.opLoc2(loc)
            else -> player.opLoc3(loc)
        }
        var ticks = 0
        while (player.coords != expected && ticks < 6) {
            advance(ticks = 1)
            ticks++
        }
        assertEquals(expected, player.coords, "$name '$op' at $at")
    }

    private fun walkable(map: CollisionFlagMap, c: CoordGrid): Boolean =
        map.isZoneAllocated(c.x, c.z, c.level) && map[c.x, c.z, c.level] and BLOCKING == 0

    private companion object {
        val EDGEVILLE_PORTAL = CoordGrid(3082, 3473, 0)
        val LOBBY_PORTAL = CoordGrid(2205, 2857, 0)
        val LOBBY = CoordGrid(2207, 2858, 0)
        val EDGEVILLE = CoordGrid(3083, 3475, 0)
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
