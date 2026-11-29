package org.rsmod.content.skills.agility

import kotlin.math.abs
import kotlin.math.sign
import org.rsmod.api.config.Constants
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.game.type.bas.UnpackedBasType
import org.rsmod.game.type.seq.SeqType
import org.rsmod.game.type.seq.SeqTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Moves the player across an agility obstacle (courses, shortcuts, Agility Pyramid, Brimhaven).
 * - Crossings with a base anim set in [AgilityBas] (log balances, tightropes, ropes, planks, ledges
 *   and handholds, monkey bars, pipes, tunnels) are WALKED one tile per tick with the BAS swapped
 *   in, like OSRS: the client picks the movement anim from the BAS on every walk step. They used to
 *   be one exactmove with the BAS swapped in, but the client does not re-pick the movement anim
 *   during an exactmove; it keeps the one it was playing when the move began, i.e. the normal walk
 *   anim whenever the player walked up to the obstacle (Ryan: walk anim across every obstacle after
 *   the first one).
 * - Other moves (jumps, swings, hurdles) stay one exactmove under the one-shot seq, after an arrive
 *   delay so the approach walk has finished, and the slide ends when the seq does so it never
 *   finishes in a stale pose.
 */
internal suspend fun ProtectedAccess.agilityCross(
    collision: CollisionFlagMap,
    seqTypes: SeqTypeList,
    seq: SeqType,
    animName: String,
    ticks: Int,
    end: CoordGrid,
) {
    val bas = AgilityBas.byAnim[animName]
    if (bas != null) {
        walkAcross(collision, bas, end)
        return
    }
    arriveDelay()
    anim(seq)
    val from = player.coords
    val seqTicks = seqTypes[seq].tickDuration
    val moveTicks = if (seqTicks in 1 until ticks) seqTicks else ticks
    exactMove(from, end, 0, moveTicks * CLIENT_CYCLES_PER_TICK, crossDirection(from, end))
    delay(ticks)
}

private suspend fun ProtectedAccess.walkAcross(
    collision: CollisionFlagMap,
    bas: UnpackedBasType,
    end: CoordGrid,
) {
    val start = player.coords
    if (start.level != end.level) {
        telejump(end)
        return
    }
    // A crossing BAS left over from a crossing that never restored it is not "the previous BAS".
    val previous = player.bas?.takeUnless { it in AgilityBas.byAnim.values }
    player.bas = bas
    try {
        player.routeDestination.clear()
        val maxSteps = maxOf(abs(end.x - start.x), abs(end.z - start.z))
        var steps = 0
        while (player.coords != end && steps < maxSteps) {
            val from = player.coords
            val to = CoordGrid(from.x + (end.x - from.x).sign, from.z + (end.z - from.z).sign, end.level)
            forceStep(collision, from, to)
            steps++
            delay(1)
        }
        // The last step is still animating on the client this tick; keep the BAS until it lands.
        delay(1)
    } finally {
        player.bas = previous
        if (player.coords != end) {
            telejump(end)
        }
    }
}

/**
 * One server-side walk step to [to], ignoring collision (obstacle tiles are often blocked, e.g. a
 * log over water), mirroring PlayerMovementProcessor so the client receives a normal walk step.
 */
private fun ProtectedAccess.forceStep(collision: CollisionFlagMap, from: CoordGrid, to: CoordGrid) {
    if (player.isVisible) {
        player.removeBlockWalkCollision(collision, from)
    }
    player.lastProcessedCoord = from
    player.coords = to
    if (player.isVisible) {
        player.addBlockWalkCollision(collision, to)
    }
    player.lastMovement = player.currentMapClock
    player.pendingStepCount = 1
}

private fun crossDirection(from: CoordGrid, to: CoordGrid): Int {
    val dx = to.x - from.x
    val dz = to.z - from.z
    return if (abs(dz) >= abs(dx)) {
        if (dz > 0) Constants.em_face_north else Constants.em_face_south
    } else {
        if (dx > 0) Constants.em_face_east else Constants.em_face_west
    }
}

private const val CLIENT_CYCLES_PER_TICK = 30
