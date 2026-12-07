package org.rsmod.content.bosses

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Callisto's Den and Hunter's End on the booted server's real map (a test scope's own map starts
 * empty): the entrance and exit caves sit where specs/callisto.toml and specs/artio.toml bind
 * them, and the entry landings, exit landings and each bear's spawn footprint are walkable.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WildBearDensMapTest {
    @Test
    fun GameTestState.`the dens' caves, landings and spawns are where the specs say`() =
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
        /** Cache loc ids (loc.sym): the entrances and the exit cave (one loc type, both dens). */
        val LOCS =
            listOf(
                Triple("wild_callisto_entrance01", CoordGrid(3291, 3849, 0), 47140),
                Triple("wild_callisto_singles_entrance01", CoordGrid(3115, 3676, 0), 47141),
                Triple("Callisto's exit cave", CoordGrid(3358, 10315, 0), 47122),
                Triple("Hunter's End exit cave", CoordGrid(1758, 11531, 0), 47122),
            )
        /** The specs' entry and exit `land` tiles. */
        val TILES =
            listOf(
                "callisto entry land" to CoordGrid(3359, 10336, 0),
                "callisto exit land" to CoordGrid(3293, 3848, 0),
                "artio entry land" to CoordGrid(1759, 11549, 0),
                "artio exit land" to CoordGrid(3116, 3675, 0),
            )
        val SPAWNS =
            listOf(
                Triple("callisto", CoordGrid(3356, 10318, 0), 5),
                Triple("artio", CoordGrid(1758, 11533, 0), 3),
            )
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
