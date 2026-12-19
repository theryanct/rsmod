package org.rsmod.content.quests.playthrough

import java.io.File
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.StepValidator
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag
import org.rsmod.routefinder.reach.ReachStrategy

/**
 * Ladders and stairs that quest scripts once moved the player straight up or down on
 * (theryanct/rsmod-backlog#1312), climbed on the real map from every side they can be clicked from.
 * Each climb must change the level and end where a player can walk on or climb straight back.
 */
@Execution(ExecutionMode.SAME_THREAD)
class LadderSidesTest {
    @Test
    fun GameTestState.`nobody is shut in by these ladders from any side`() {
        val strict = PlaythroughMode.strict
        val wrong = ArrayList<String>()
        try {
            runBotScope { deps, mapLocs, realCollision ->
                val real = checkNotNull(mapLocs) { "no real objects" }
                val map = checkNotNull(realCollision) { "no real collision" }
                val session = BotSession(this, deps, real, map, File("."))
                player.setBaseLevel(stats.hitpoints, 99)
                repeat(16) { advance() }
                fun go(to: CoordGrid) {
                    session.handle("close")
                    player.setCurrentLevel(stats.hitpoints, 99)
                    session.handle("tele ${to.x} ${to.z} ${to.level}")
                }
                for ((name, at) in LADDERS) {
                    val loc = real.findAll(ZoneKey.from(at)).first { it.coords == at && locTypes[it].internalName == name }
                    val type = locTypes[loc]
                    val op = type.op.filterNotNull().first { it.startsWith("Climb") }
                    val span = maxOf(type.width, type.length)
                    val sides =
                        (-1..span).flatMap { dx -> (-1..span).map { dz -> at.translate(dx, dz) } }.filter { side ->
                            map.isZoneAllocated(side.x, side.z, side.level) &&
                                map[side.x, side.z, side.level] and BLOCKED == 0 &&
                                room(map, side) > CLOSED &&
                                ReachStrategy.reached(
                                    flags = map,
                                    level = at.level,
                                    srcX = side.x,
                                    srcZ = side.z,
                                    destX = at.x,
                                    destZ = at.z,
                                    destWidth = type.width,
                                    destLength = type.length,
                                    srcSize = 1,
                                    locAngle = loc.angleId,
                                    locShape = loc.shapeId,
                                    blockAccessFlags = type.forceApproachFlags,
                                )
                        }
                    if (sides.isEmpty()) wrong += "$name ${show(at)}: no side to climb it from"
                    for (side in sides) {
                        go(side)
                        val said = session.handle("loc $name $op").lines().first()
                        repeat(SETTLE) { advance() }
                        val to = player.coords
                        val room = room(map, to)
                        var back = ""
                        if (room <= CLOSED) {
                            val other = if (name.endsWith("_up")) name.removeSuffix("_up") + "_down" else name.removeSuffix("_down") + "_up"
                            session.handle("loc $other ${if (other.endsWith("_up")) "Climb-up" else "Climb-down"}")
                            repeat(SETTLE) { advance() }
                            back = " back=${show(player.coords)}"
                        }
                        println("LADDER-SIDE $name ${show(at)} from ${show(side)} to ${show(to)} room=$room$back | ${said.take(200)}")
                        val what = "$name ${show(at)} from ${show(side)} to ${show(to)}"
                        if (to.level == at.level) wrong += "$what: not climbed ($said)"
                        else if (room <= CLOSED && player.coords.level != at.level) wrong += "$what: shut in ($room tiles)"
                    }
                }
            }
        } finally {
            PlaythroughMode.strict = strict
        }
        check(wrong.isEmpty()) { "${wrong.size} wrong:\n" + wrong.joinToString("\n") }
    }

    private fun show(c: CoordGrid): String = "${c.x},${c.z},${c.level}"

    /** How many tiles can be walked to from [from], up to [LIMIT]. */
    private fun room(map: CollisionFlagMap, from: CoordGrid): Int {
        val steps = StepValidator(map)
        val seen = hashSetOf(from)
        val queue = ArrayDeque(listOf(from))
        while (queue.isNotEmpty() && seen.size < LIMIT) {
            val at = queue.removeFirst()
            for ((dx, dz) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)) {
                val next = at.translate(dx, dz)
                if (next in seen || !map.isZoneAllocated(next.x, next.z, next.level)) continue
                if (steps.canTravel(at.level, at.x, at.z, dx, dz)) {
                    seen += next
                    queue += next
                }
            }
        }
        return seen.size
    }

    private companion object {
        const val SETTLE = 4
        const val LIMIT = 60

        /** A spot this small counts as closed: no way on unless the ladder can be climbed back. */
        const val CLOSED = 3
        const val BLOCKED = CollisionFlag.BLOCK_WALK or CollisionFlag.LOC
        private const val UP = "area_sanguine_ghetto_ladder_up"
        private const val DOWN = "area_sanguine_ghetto_ladder_down"

        val LADDERS =
            listOf(
                "carnillean_stairs" to CoordGrid(2568, 3268, 0),
                "carnillean_stairstop" to CoordGrid(2568, 3268, 1),
                UP to CoordGrid(2647, 3221, 2),
                DOWN to CoordGrid(2647, 3221, 3),
                // Meiyerditch, without a travel row
                UP to CoordGrid(3613, 3244, 0),
                UP to CoordGrid(3621, 3245, 0),
                UP to CoordGrid(3608, 3302, 0),
                UP to CoordGrid(3623, 3308, 0),
                // Meiyerditch, with one
                UP to CoordGrid(3601, 3215, 0),
                UP to CoordGrid(3603, 3202, 0),
                UP to CoordGrid(3603, 3222, 0),
                UP to CoordGrid(3618, 3219, 0),
                UP to CoordGrid(3622, 3218, 0),
                UP to CoordGrid(3626, 3251, 0),
                UP to CoordGrid(3629, 3240, 0),
                UP to CoordGrid(3631, 3258, 0),
                UP to CoordGrid(3611, 3201, 1),
                UP to CoordGrid(3625, 3203, 1),
                UP to CoordGrid(3630, 3239, 1),
                UP to CoordGrid(3620, 3317, 0),
                UP to CoordGrid(3608, 3291, 1),
                UP to CoordGrid(3632, 3274, 1),
                DOWN to CoordGrid(3630, 3239, 2),
                DOWN to CoordGrid(3610, 3210, 3),
                DOWN to CoordGrid(3626, 3292, 1),
                DOWN to CoordGrid(3608, 3291, 2),
            )
    }
}
