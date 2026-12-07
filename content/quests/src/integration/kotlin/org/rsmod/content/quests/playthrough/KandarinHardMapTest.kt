package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.KandarinHardScript
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * KandarinHardScript's tiles on the booted server's real map (a test scope's own map starts
 * empty): the Shadow Dungeon ladders sit where the script binds them, and the ladder landings, the
 * courthouse door tiles and the Shadow Hound spawns are walkable.
 */
@Execution(ExecutionMode.SAME_THREAD)
class KandarinHardMapTest {
    @Test
    fun GameTestState.`the shadow dungeon ladders, landings and hound spawns are real`() =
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
            check(bad.isEmpty()) { bad.joinToString("\n") }
        }

    private fun walkable(map: CollisionFlagMap, c: CoordGrid): Boolean =
        map.isZoneAllocated(c.x, c.z, c.level) && map[c.x, c.z, c.level] and BLOCKING == 0

    private companion object {
        /** loc.sym ids: fd_shadowladder1 (the surface multiloc), fd_shadowladder (the dungeon's). */
        val LOCS =
            listOf(
                Triple("surface ladder", CoordGrid(2547, 3421, 0), 6560),
                Triple("dungeon ladder", CoordGrid(2629, 5072, 0), 6450),
            )
        val TILES =
            listOf(
                "dungeon landing" to KandarinHardScript.SHADOW_DUNGEON_LANDING,
                "surface landing" to KandarinHardScript.SHADOW_SURFACE_LANDING,
                "courthouse outside" to CoordGrid(2735, 3472, 0),
                "courthouse inside" to CoordGrid(2735, 3471, 0),
            ) +
                listOf(
                        2717 to 5081, 2718 to 5108, 2721 to 5104, 2726 to 5091, 2731 to 5060,
                        2732 to 5073, 2740 to 5083, 2742 to 5103, 2747 to 5094, 2694 to 5067,
                    )
                    .map { (x, z) -> "shadow hound spawn" to CoordGrid(x, z, 0) }
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
