package org.rsmod.content.skills.agility

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.map.CoordGrid

/**
 * Ryan's find: on courses the player played the normal walk anim across obstacles after the first
 * one. Runs Draynor rooftop steps 2 and 3 (two tightropes) back to back through the real op path,
 * each approached by walking, and checks every tick of each crossing: the player moves one tile
 * per tick (a walk step, so the client uses the BAS walk anim) with the log-balance BAS set, never
 * a multi-tile jump.
 */
class AgilityCrossingTest {
    @Test
    fun GameTestState.`draynor tightropes are walked under the crossing bas every tick`() {
        val map = collision
        runGameTest(Agility::class) {
            // A flat roof: the real map's edge/wall flags around the ropes would decide the approach
            // tile; this test is about the crossing, so clear the area (locs placed below add theirs).
            for (x in 3084..3106) {
                for (z in 3262..3282) {
                    map.allocateIfAbsent(x, z, 3)
                    map[x, z, 3] = 0
                }
            }
            player.stats[stats.agility] = 99
            // On the roof after step 1 (the rough wall lands on 3102,3279), level with the rope.
            player.teleport(CoordGrid(3102, 3277, 3))

            // Step 2: tightrope east -> west along z 3277 (start 3099, end 3090), approached from the east.
            val rope1 = place("rooftops_draynor_tightrope_1", EAST, eastEdgeX = 3098, southZ = 3277)
            opAgility(rope1)
            cross("tightrope 1", CoordGrid(3090, 3277, 3)) { it.z == 3277 && it.x in 3091..3098 }

            // Step 3: walk ~2 tiles to the second tightrope, north -> south along x 3092.
            val rope2 = place("rooftops_draynor_tightrope_2", NORTH, westX = 3092, northEdgeZ = 3275)
            opAgility(rope2)
            cross("tightrope 2", CoordGrid(3092, 3267, 3)) { it.x == 3092 && it.z in 3268..3274 }
        }
    }

    /**
     * Places [name] so its footprint ends on the given edge, at an angle whose force-approach flags
     * leave the [approach] side open (the real loc's angle/footprint is not known here).
     */
    private fun GameTestScope.place(
        name: String,
        approach: Int,
        eastEdgeX: Int? = null,
        westX: Int? = null,
        southZ: Int? = null,
        northEdgeZ: Int? = null,
    ): BoundLocInfo {
        val type = locTypes[AgilityLocs.byName.getValue(name)]
        val angle = LocAngle.entries.first { (rotate(it.id, type.forceApproachFlags) and approach) == 0 }
        val odd = (angle.id and 1) != 0
        val width = if (odd) type.length else type.width
        val length = if (odd) type.width else type.length
        val x = westX ?: (checkNotNull(eastEdgeX) - (width - 1))
        val z = southZ ?: (checkNotNull(northEdgeZ) - (length - 1))
        println(
            "AGILITY place $name ${type.width}x${type.length} shapes=${type.shapes.toList()} " +
                "approach=${type.forceApproachFlags} angle=$angle at $x,$z"
        )
        return placeMapLoc(CoordGrid(x, z, 3), type, angle = angle)
    }

    /** Same as routefinder Rotations.rotate(angle, blockAccessFlags). */
    private fun rotate(angle: Int, blockAccessFlags: Int): Int {
        val flags = blockAccessFlags and 0xF
        return if (angle == 0) flags else ((flags shl angle) and 0xF) or (flags shr (4 - angle))
    }

    /** The op Agility binds: the loc type's first non-Examine op. */
    private fun GameTestScope.opAgility(loc: BoundLocInfo) {
        val ops = locTypes[loc].op
        when (ops.indexOfFirst { it != null && !it.equals("Examine", ignoreCase = true) } + 1) {
            1 -> player.opLoc1(loc)
            2 -> player.opLoc2(loc)
            3 -> player.opLoc3(loc)
            4 -> player.opLoc4(loc)
            5 -> player.opLoc5(loc)
            else -> error("No op on ${loc.id}: ${ops.toList()}")
        }
    }

    private fun GameTestScope.cross(label: String, end: CoordGrid, onObstacle: (CoordGrid) -> Boolean) {
        val log = StringBuilder()
        var previous = player.coords
        var onObstacleTicks = 0
        var arrived = false
        for (tick in 1..40) {
            advance()
            val now = player.coords
            val bas = player.bas
            val step = maxOf(kotlin.math.abs(now.x - previous.x), kotlin.math.abs(now.z - previous.z))
            val messages = client.filterIsInstance<MessageGame>().map { it.message }
            log.append("AGILITY $label tick $tick $now step=$step bas=${bas?.internalName} mes=$messages\n")
            if (bas == AgilityBas.logbalance || onObstacle(now)) {
                check(step <= 1) { "$label: moved $step tiles in one tick (exactmove/telejump).\n$log" }
            }
            if (onObstacle(now)) {
                onObstacleTicks++
                check(bas == AgilityBas.logbalance) {
                    "$label: on the obstacle at $now without the crossing BAS (${bas?.internalName}).\n$log"
                }
            }
            previous = now
            if (now == end && bas == null) {
                arrived = true
                break
            }
        }
        print(log)
        check(arrived) { "$label: never arrived at $end with the BAS restored.\n$log" }
        check(onObstacleTicks >= 5) { "$label: only $onObstacleTicks ticks on the obstacle.\n$log" }
    }

    private companion object {
        /** BlockAccessFlag bits. */
        const val NORTH = 0x1
        const val EAST = 0x2
    }
}
