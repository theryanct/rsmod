package org.rsmod.content.bosses

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.flag.CollisionFlag
import org.rsmod.routefinder.reach.ReachStrategy

/**
 * Temporary diagnostic (removed before the PR): for each map-placed climb row, the partner loc at
 * its landing and the open tiles from which the game's ReachStrategy reaches it (its approach
 * side), nearest the climber's origin first.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MapClimbApproachDiagTest {
    @Test
    fun GameTestState.`diag map-placed approach tiles`() = runAdvancedGameTest { advanced ->
        val real = advanced.readOnly.collision
        val registry = advanced.readOnly.locRegistry
        // generic-locs is not on this module's classpath: read the repo file (tests run inside the repo).
        var dir: java.io.File? = java.io.File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !java.io.File(dir, HAND).isFile) dir = dir.parentFile
        val text = java.io.File(checkNotNull(dir) { "$HAND not found above ${System.getProperty("user.dir")}" }, HAND).readText()
        val rows =
            text.substringAfter("# Climbs placed from the cache map", "").lines().drop(1).filter {
                it.isNotBlank() && !it.startsWith("#")
            }
        val blocking = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
        val out = StringBuilder("DIAG rows=${rows.size}\n")
        for (row in rows) {
            val p = row.split('\t')
            val origin = CoordGrid(p[2].toInt(), p[3].toInt(), p[4].toInt())
            val dest = CoordGrid(p[5].toInt(), p[6].toInt(), p[7].toInt())
            fun open(c: CoordGrid) = real.isZoneAllocated(c.x, c.z, c.level) && real[c.x, c.z, c.level] and blocking == 0
            val partner =
                registry.findAll(ZoneKey.from(dest)).firstOrNull { loc ->
                    loc.coords == dest && cacheTypes.locs[loc.id]?.op?.any { op ->
                        op != null && (op.contains("up", true) || op.contains("down", true) ||
                            op.contains("climb", true) || op.contains("enter", true) || op.contains("open", true))
                    } == true
                }
            if (partner == null) {
                out.append("ROW ${p[10]} ${p[2]},${p[3]},${p[4]} dest=${p[5]},${p[6]},${p[7]} NOPARTNER open=${open(dest)}\n")
                continue
            }
            val bound = BoundLocInfo(partner, checkNotNull(cacheTypes.locs[partner.id]))
            val reach = ArrayList<CoordGrid>()
            for (dx in -4..4) for (dz in -4..4) {
                val c = dest.translate(dx, dz)
                if (!open(c)) continue
                val ok =
                    ReachStrategy.reached(
                        flags = real,
                        level = c.level,
                        srcX = c.x,
                        srcZ = c.z,
                        destX = bound.coords.x,
                        destZ = bound.coords.z,
                        destWidth = bound.width,
                        destLength = bound.length,
                        srcSize = 1,
                        locAngle = bound.angleId,
                        locShape = bound.shapeId,
                        blockAccessFlags = bound.forceApproachFlags,
                    )
                if (ok) reach += c
            }
            val sorted =
                reach.sortedWith(
                    compareBy({ maxOf(kotlin.math.abs(it.x - origin.x), kotlin.math.abs(it.z - origin.z)) }, { it.x }, { it.z })
                )
            out.append(
                "ROW ${p[10]} ${p[2]},${p[3]},${p[4]} dest=${p[5]},${p[6]},${p[7]} partner=${partner.id} " +
                    "w=${bound.width} l=${bound.length} angle=${bound.angleId} shape=${bound.shapeId} " +
                    "approach=${bound.forceApproachFlags} destOpen=${open(dest)} " +
                    "reach=${sorted.joinToString(" ") { "${it.x},${it.z}" }}\n"
            )
        }
        error(out.toString())
    }

    private companion object {
        const val HAND = "content/generic/generic-locs/src/main/resources/org/rsmod/content/generic/locs/transports/loc_transports_hand.tsv"
    }
}
