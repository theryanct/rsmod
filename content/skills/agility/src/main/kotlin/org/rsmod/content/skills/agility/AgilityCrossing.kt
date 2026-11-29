package org.rsmod.content.skills.agility

import kotlin.math.abs
import kotlin.math.sign
import org.rsmod.api.config.Constants
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.game.entity.Player
import org.rsmod.game.type.bas.UnpackedBasType
import org.rsmod.game.type.seq.SeqType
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
 * - Other moves (jumps, swings, hurdles, ziplines) stay one exactmove under the one-shot seq, after
 *   an arrive delay so the approach walk has finished (otherwise the client slides in the walk
 *   anim). A move to another plane (the Al Kharid zipline ends a floor lower) exactmoves across on
 *   the take-off plane and drops onto [end] at the landing.
 * Every path ends in [agilityLand]: the seq is cleared (a looping seq such as zipline_slide used to
 * hold the player in its pose, unable to move) and the player is put on [end], also when the
 * crossing is interrupted.
 */
internal suspend fun ProtectedAccess.agilityCross(
    collision: CollisionFlagMap,
    seq: SeqType,
    animName: String,
    ticks: Int,
    end: CoordGrid,
    start: CoordGrid? = null,
) {
    AgilityTrace.report(player, AgilityTrace.Event.Anim(animName))
    // The obstacle's take-off tile, when the player stands next to it (the op route stops beside
    // the loc, e.g. on the roof beside a tightrope's first tile).
    val here = player.coords
    val takeOff = start?.takeIf { it != here && it.level == here.level && it.chebyshev(here) <= 1 }
    val bas = AgilityBas.byAnim[animName]
    if (bas != null) {
        walkAcross(collision, bas, end, takeOff)
        return
    }
    try {
        arriveDelay()
        // Jumps and swings take off from the start tile (2004Scape p_teleports onto it): from the
        // tile beside it the exactmove would run diagonally off the obstacle line.
        if (takeOff != null) teleport(takeOff)
        anim(seq)
        val from = player.coords
        val across = CoordGrid(end.x, end.z, from.level)
        if (across != from) {
            val cycles = ticks * CLIENT_CYCLES_PER_TICK
            AgilityTrace.report(player, AgilityTrace.Event.ExactMove(from, across, cycles))
            exactMove(from, across, 0, cycles, crossDirection(from, across))
        }
        delay(ticks)
    } finally {
        agilityLand(end)
    }
}

/**
 * Landing for every agility move: clears the obstacle seq (looping crossing seqs never end on
 * their own) and puts the player on [end] when the move did not get there (a plane change, or a
 * crossing interrupted part-way).
 */
internal fun ProtectedAccess.agilityLand(end: CoordGrid) {
    resetAnim()
    if (player.coords != end) {
        telejump(end)
    }
    AgilityTrace.report(player, AgilityTrace.Event.Land(player.coords))
}

/**
 * Test hook: every agility move reports the obstacle anim it plays (agility.tsv / pyramid /
 * brimhaven anim name), its exactmove and its landing (seq cleared), so course runners can check a
 * course obstacle was not taken over by a generic handler (e.g. the stile anim on an obstacle net)
 * and that every move ended in [agilityLand]. Null outside tests.
 */
object AgilityTrace {
    sealed interface Event {
        data class Anim(val name: String) : Event

        data class ExactMove(val from: CoordGrid, val to: CoordGrid, val cycles: Int) : Event

        data class Land(val coords: CoordGrid) : Event
    }

    @Volatile var listener: ((Player, Event) -> Unit)? = null

    internal fun report(player: Player, event: Event) {
        listener?.invoke(player, event)
    }
}

private suspend fun ProtectedAccess.walkAcross(
    collision: CollisionFlagMap,
    bas: UnpackedBasType,
    end: CoordGrid,
    takeOff: CoordGrid? = null,
) {
    val start = player.coords
    if (start.level != end.level) {
        agilityLand(end)
        return
    }
    // A crossing BAS left over from a crossing that never restored it is not "the previous BAS".
    val previous = player.bas?.takeUnless { it in AgilityBas.byAnim.values }
    player.bas = bas
    try {
        player.routeDestination.clear()
        if (takeOff != null) {
            // Onto the obstacle's first tile, under the crossing BAS.
            forceStep(collision, player.coords, takeOff)
            delay(1)
        }
        val maxSteps = player.coords.chebyshev(end)
        var steps = 0
        while (player.coords != end && steps < maxSteps) {
            val from = player.coords
            forceStep(collision, from, nextStep(from, end))
            steps++
            delay(1)
        }
        // The last step is still animating on the client this tick; keep the BAS until it lands.
        delay(1)
    } finally {
        player.bas = previous
        agilityLand(end)
    }
}

/**
 * One step from [from] towards [end] along the obstacle: the longer axis first, diagonal only once
 * both axes have the same distance left. (Stepping both axes at once took the side step first: the
 * Draynor narrow wall, 3089,3265 -> 3088,3261, then sidestepped through the air beside the wall.)
 */
internal fun nextStep(from: CoordGrid, end: CoordGrid): CoordGrid {
    val dx = end.x - from.x
    val dz = end.z - from.z
    val stepX = if (abs(dx) >= abs(dz)) dx.sign else 0
    val stepZ = if (abs(dz) >= abs(dx)) dz.sign else 0
    return CoordGrid(from.x + stepX, from.z + stepZ, end.level)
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

private fun CoordGrid.chebyshev(other: CoordGrid): Int = maxOf(abs(x - other.x), abs(z - other.z))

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
