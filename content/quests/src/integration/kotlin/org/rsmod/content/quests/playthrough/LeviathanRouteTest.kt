@file:OptIn(InternalApi::class)

package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.annotations.InternalApi
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.leviathan.LeviathanScript
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.StepValidator
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The Leviathan's arena on the Scar's island, on the real map (specs/leviathan.toml, leviathan/Leviathan.kt). The fill
 * is the engine's own step rules from inside the handholds (2070,6368) and from the island's rowboat landing:
 * - The arena is closed: from inside, its tiles stay in the spec's box and never reach the island; the island side of
 *   the handholds (the exit land, the safe logout) is the island's.
 * - The pool holds it: no pool tile is walkable, nor any tile beside its 7x7 (melee can't reach it); its bite's tiles
 *   are walkable.
 * - Its enrage depends on the pathfinder: each corner's 3x3, the north-west first, stands on walkable floor, and so
 *   does every 3x3 of its clockwise loop, each step one the engine lets a 3x3 make; the player walks to each corner.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class LeviathanRouteTest {
    @Test
    fun GameTestState.`its arena is closed, the pool holds it, and the pathfinder's corners and loop are walkable`() {
        val flags = checkNotNull(realCollision()) { "no real collision loaded" }
        val inside = fill(flags, LeviathanScript.ENTRY_LAND)
        val island = fill(flags, ISLAND_LAND)
        println("LEVIATHAN-ROUTE-FILL island ${island.size}, inside ${inside.size}")
        val bad = ArrayList<String>()
        if (inside.size < MIN_INSIDE) bad += "only ${inside.size} tiles inside the handholds"
        if (EXIT_LAND !in island) bad += "the exit land $EXIT_LAND isn't the island's"
        if (inside.any { it in island }) bad += "the arena reaches the island: ${inside.filter { it in island }.take(5)}"
        val outBox = inside.filter { it.x !in BOX_X || it.z !in BOX_Z }
        if (outBox.isNotEmpty()) bad += "inside tiles out of the spec's box: ${outBox.take(5)}"
        val pool = inside.filter { LeviathanScript.inPool(it) }
        if (pool.isNotEmpty()) bad += "walkable pool tiles: ${pool.take(5)}"
        val beside = inside.filter { touchesFootprint(it) }
        if (beside.isNotEmpty()) bad += "tiles in melee reach of its 7x7: ${beside.take(5)}"
        if (inside.none { LeviathanScript.nextToPool(it) }) bad += "no tile beside the pool for its bite"
        for (corner in LeviathanScript.CORNERS) if (corner !in LeviathanScript.LOOP) bad += "the corner $corner isn't on the loop"
        for (corner in LeviathanScript.CORNERS) {
            val off = LeviathanScript.footprint(corner).filter { it !in inside }
            if (off.isNotEmpty()) bad += "the corner $corner's 3x3 is off the floor at $off"
        }
        val steps = StepValidator(flags)
        val loop = LeviathanScript.LOOP
        for (i in loop.indices) {
            val at = loop[i]
            val next = loop[(i + 1) % loop.size]
            val off = LeviathanScript.footprint(at).filter { it !in inside }
            if (off.isNotEmpty()) bad += "the loop's 3x3 at $at is off the floor at $off"
            val dx = next.x - at.x
            val dz = next.z - at.z
            if (kotlin.math.abs(dx) + kotlin.math.abs(dz) != 1) bad += "the loop jumps from $at to $next"
            else if (!steps.canTravel(at.level, at.x, at.z, dx, dz, size = LeviathanScript.PATHFINDER_SIZE)) bad += "a 3x3 can't step from $at to $next"
        }
        check(bad.isEmpty()) { "Leviathan arena:\n" + bad.joinToString("\n") }
        assertTrue(LeviathanScript.CORNERS.all { it in inside }) { "the player can't walk to every corner" }
    }

    /** The tiles walkable from [from] (cardinal steps, the engine's step rules), within the search box. */
    private fun fill(flags: CollisionFlagMap, from: CoordGrid): Set<CoordGrid> {
        val steps = StepValidator(flags)
        val seen = hashSetOf(from)
        val queue = ArrayDeque(listOf(from))
        while (queue.isNotEmpty()) {
            val at = queue.removeFirst()
            for ((dx, dz) in CARDINALS) {
                val next = at.translate(dx, dz)
                if (next in seen || next.x !in X1..X2 || next.z !in Z1..Z2) continue
                if (!flags.isZoneAllocated(next.x, next.z, next.level) || !steps.canTravel(at.level, at.x, at.z, dx, dz)) continue
                seen += next
                queue += next
            }
        }
        return seen
    }

    /** [c] is beside (not diagonally) its 7x7 at the spec's spawn: a tile its melee op is made from. */
    private fun touchesFootprint(c: CoordGrid): Boolean {
        val inX = c.x in SPAWN.x until SPAWN.x + SIZE
        val inZ = c.z in SPAWN.z until SPAWN.z + SIZE
        return (inX && (c.z == SPAWN.z - 1 || c.z == SPAWN.z + SIZE)) || (inZ && (c.x == SPAWN.x - 1 || c.x == SPAWN.x + SIZE))
    }

    private companion object {
        /** The island's rowboat landing (loc_transports_hand.tsv dt2_scar_boat_camp). */
        val ISLAND_LAND = CoordGrid(2066, 6370, 0)
        /** specs/leviathan.toml: its exit land, its spawn (7x7), its box. */
        val EXIT_LAND = CoordGrid(2069, 6368, 0)
        val SPAWN = CoordGrid(2078, 6369, 0)
        const val SIZE = 7
        val BOX_X = 2070..2092
        val BOX_Z = 6362..6383
        /** The fill read on the real map (CI 51890453970): 320 tiles. */
        const val MIN_INSIDE = 300
        const val X1 = 2056
        const val X2 = 2102
        const val Z1 = 6352
        const val Z2 = 6395
        val CARDINALS = listOf(0 to 1, 0 to -1, 1 to 0, -1 to 0)
    }
}
