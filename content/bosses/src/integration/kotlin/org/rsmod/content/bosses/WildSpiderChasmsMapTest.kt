package org.rsmod.content.bosses

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The Silk Chasm and the Web Chasm on the booted server's real map (a test scope's own map starts
 * empty): the entrances and exit caves sit where specs/venenatis.toml and specs/spindel.toml bind
 * them (the chasm floors are level 2), and the landings and each spider's spawn footprint are walkable.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WildSpiderChasmsMapTest {
    @Test
    fun GameTestState.`the chasms' caves, landings and spawns are where the specs say`() =
        runAdvancedGameTest { advanced ->
            val real = advanced.readOnly.collision
            val locs = advanced.readOnly.locRegistry
            val bad = ArrayList<String>()
            for ((what, at, id) in LOCS) if (locs.findType(at, id) == null) bad += "no $what (loc $id) at $at"
            for ((what, c) in TILES) {
                if (walkable(real, c)) continue
                val near = (-3..3).flatMap { dx -> (-3..3).map { dz -> c.translate(dx, dz) } }.filter { walkable(real, it) }
                bad += "$what $c is not walkable; walkable within 3: ${near.joinToString { "${it.x},${it.z}" }}"
            }
            for ((what, sw, size) in SPAWNS) {
                for (x in 0 until size) for (z in 0 until size) {
                    val c = sw.translate(x, z)
                    if (!walkable(real, c)) bad += "$what spawn footprint $c is not walkable"
                }
            }
            check(bad.isEmpty()) { bad.joinToString("\n") }
        }

    private fun walkable(map: CollisionFlagMap, c: CoordGrid): Boolean =
        map.isZoneAllocated(c.x, c.z, c.level) && map[c.x, c.z, c.level] and BLOCKING == 0

    private companion object {
        /** Cache loc ids (loc.sym): the entrances and the exit cave (one loc type, both chasms). */
        val LOCS =
            listOf(
                Triple("wild_venanatis_entrance01", CoordGrid(3321, 3794, 0), 47077),
                Triple("wild_venenatis_singles_entrance01", CoordGrid(3183, 3744, 0), 47078),
                Triple("Silk Chasm exit cave", CoordGrid(3422, 10183, 2), 47000),
                Triple("Web Chasm exit cave", CoordGrid(1630, 11527, 2), 47000),
            )
        /** The specs' entry and exit `land` tiles. */
        val TILES =
            listOf(
                "venenatis entry land" to CoordGrid(3423, 10211, 2),
                "venenatis exit land" to CoordGrid(3321, 3792, 0),
                "spindel entry land" to CoordGrid(1631, 11555, 2),
                "spindel exit land" to CoordGrid(3184, 3743, 0),
            )
        val SPAWNS =
            listOf(
                Triple("venenatis", CoordGrid(3421, 10201, 2), 4),
                Triple("spindel", CoordGrid(1629, 11545, 2), 4),
            )
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
