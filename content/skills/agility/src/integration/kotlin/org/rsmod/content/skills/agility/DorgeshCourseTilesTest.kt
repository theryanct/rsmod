package org.rsmod.content.skills.agility

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.skills.agility.dorgesh.DorgeshCourse
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Dorgesh-Kaan Agility Course: every grapple / steps tile in [DorgeshCourse] is walkable in the
 * booted server's real collision (the agility.tsv rows are covered by [AgilityLandingTilesTest]).
 * Prints the course's walk map (planes 2 and 3) and the nearest walkable tile of any bad one, so
 * authored tiles can be fixed from one CI log.
 */
class DorgeshCourseTilesTest {
    @Test
    fun GameTestState.`dorgesh course tiles are walkable`() = runAdvancedGameTest { advanced ->
        val collision = advanced.readOnly.collision
        val map = listOf(3, 2).joinToString("\n") { courseMap(collision, it) }
        val bad = ArrayList<String>()
        for ((label, tile) in DorgeshCourse.TILES) {
            val flags = AgilityCourseData.blockedFlags(collision, tile) ?: continue
            bad += "$label at ${tile.x},${tile.z},${tile.level}: $flags; nearest walkable ${nearest(collision, tile)}"
        }
        bad.forEach { println("BAD DORGESH TILE $it") }
        // The map goes in the failure message: CI logs don't show test stdout.
        assertTrue(bad.isEmpty()) { "Dorgesh-Kaan course tiles not walkable:\n" + bad.joinToString("\n") + "\n" + map }
    }

    private fun courseMap(collision: CollisionFlagMap, level: Int): String {
        val out = StringBuilder()
        out.append("DORGESH MAP plane $level, x $MIN_X..$MAX_X (left to right), z $MAX_Z..$MIN_Z (top to bottom)\n")
        out.append("DORGESH MAP legend: '.' walkable, '#' BLOCK_WALK, 'L' loc, ' ' no zone\n")
        for (z in MAX_Z downTo MIN_Z) {
            val row = StringBuilder()
            for (x in MIN_X..MAX_X) {
                row.append(
                    when {
                        !collision.isZoneAllocated(x, z, level) -> ' '
                        collision[x, z, level] and CollisionFlag.BLOCK_WALK != 0 -> '#'
                        collision[x, z, level] and CollisionFlag.LOC != 0 -> 'L'
                        else -> '.'
                    }
                )
            }
            out.append("DORGESH MAP $level z=$z $row\n")
        }
        return out.toString()
    }

    private fun nearest(collision: CollisionFlagMap, tile: CoordGrid): String {
        for (r in 1..4) {
            for (dx in -r..r) {
                for (dz in -r..r) {
                    if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dz)) != r) continue
                    val c = tile.translate(dx, dz)
                    if (AgilityCourseData.blockedFlags(collision, c) == null) return "${c.x},${c.z},${c.level}"
                }
            }
        }
        return "none within 4"
    }

    private companion object {
        const val MIN_X = 2696
        const val MAX_X = 2748
        const val MIN_Z = 5186
        const val MAX_Z = 5250
    }
}
