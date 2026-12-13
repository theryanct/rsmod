package org.rsmod.content.generic.locs.transports

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.locs.ladders.LadderFallback
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid

/** Temporary diagnostic (removed before the PR): where does hunterguild_stairs_up01 take a player? */
@Execution(ExecutionMode.SAME_THREAD)
class HunterGuildStairsDiagTest {
    @Test
    fun GameTestState.`diag west stand, angle west`() =
        runGameTest(TransportFallback::class, LadderFallback::class) { diag(LocAngle.West, -1, 0) }

    @Test
    fun GameTestState.`diag south stand, angle south`() =
        runGameTest(TransportFallback::class, LadderFallback::class) { diag(LocAngle.South, 0, -1) }

    @Test
    fun GameTestState.`diag north stand at row origin, angle north`() =
        runGameTest(TransportFallback::class, LadderFallback::class) { diag(LocAngle.North, 0, 3) }

    @Test
    fun GameTestState.`diag east stand, angle east`() =
        runGameTest(TransportFallback::class, LadderFallback::class) { diag(LocAngle.East, 3, 0) }

    private fun GameTestScope.diag(angle: LocAngle, dx: Int, dz: Int) {
        val type = findLocTypes { it.internalName == "hunterguild_stairs_up01" }.first()
        val at = CoordGrid(1557, 9448, 0)
        val stand = at.translate(dx, dz)
        allocZoneCollision(at)
        allocZoneCollision(stand)
        val loc = placeMapLoc(at, type, LocShape.CentrepieceStraight, angle)
        player.teleport(stand)
        player.opLoc1(loc)
        val trail = ArrayList<CoordGrid>()
        repeat(12) {
            advance(ticks = 1)
            trail += player.coords
        }
        error(
            "DIAG id=${type.id} w=${type.width} l=${type.length} approach=${type.forceApproachFlags} " +
                "ops=${type.op.toList()} angle=$angle stand=$stand trail=${trail.distinct()}"
        )
    }
}
