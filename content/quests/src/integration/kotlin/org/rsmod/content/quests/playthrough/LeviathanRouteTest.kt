@file:OptIn(InternalApi::class)

package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.annotations.InternalApi
import org.rsmod.api.testing.GameTestState
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.StepValidator
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The Leviathan's arena on the Scar's island, on the real map (Wiki "The Leviathan", "The Leviathan/Strategies").
 * Prints LEVIATHAN-ROUTE-GRID: the box's tiles walkable from the island's rowboat landing (o), from inside the
 * handholds (x), other open tiles (.), blocked (#), and LEVIATHAN-ROUTE-LOC lines for the box's named locs.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class LeviathanRouteTest {
    @Test
    fun GameTestState.`her arena on the real map, from the island and from inside the handholds`() {
        val flags = checkNotNull(realCollision()) { "no real collision loaded" }
        val locs = checkNotNull(realMapLocs()) { "no real objects loaded" }
        val island = fill(flags, ISLAND_LAND)
        val inside = fill(flags, INSIDE)
        println("LEVIATHAN-ROUTE-FILL island ${island.size}, inside ${inside.size}")
        println("LEVIATHAN-ROUTE-GRID x $X1..$X2, north row first")
        for (z in Z2 downTo Z1) {
            val row = StringBuilder()
            for (x in X1..X2) {
                val c = CoordGrid(x, z, 0)
                val f = if (flags.isZoneAllocated(x, z, 0)) flags[x, z, 0] else -1
                row.append(
                    when {
                        c in island && c in inside -> 'b'
                        c in island -> 'o'
                        c in inside -> 'x'
                        f == -1 -> '?'
                        f and BLOCKS != 0 -> '#'
                        else -> '.'
                    }
                )
            }
            println("LEVIATHAN-ROUTE-GRID $z $row")
        }
        val names = cacheTypes.locs.types
        val seen = HashSet<String>()
        for (x in X1..X2 step 8) for (z in Z1..Z2 step 8) {
            for (loc in locs.findAll(ZoneKey.from(CoordGrid(x, z, 0))).toList()) {
                val name = names[loc.id]?.internalName ?: "${loc.id}"
                if (!name.startsWith("leviathan") && !name.startsWith("dt2_scar_boat") && !name.contains("wall_climb")) continue
                val line = "$name ${loc.id} ${loc.coords.x},${loc.coords.z} shape ${loc.shape} angle ${loc.angle}"
                if (seen.add(line)) println("LEVIATHAN-ROUTE-LOC $line")
            }
        }
        assertTrue(island.size > 1) { "the island's landing $ISLAND_LAND walks nowhere" }
    }

    /** The tiles walkable from [from] (cardinal steps, the engine's step rules), within the box. */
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

    private companion object {
        /** The island's rowboat landing (loc_transports_hand.tsv dt2_scar_boat_camp). */
        val ISLAND_LAND = CoordGrid(2066, 6370, 0)
        /** Two tiles east of the handholds at 2070,6368 (their climb). */
        val INSIDE = CoordGrid(2072, 6368, 0)
        const val X1 = 2056
        const val X2 = 2102
        const val Z1 = 6352
        const val Z2 = 6395
        const val BLOCKS = CollisionFlag.BLOCK_WALK or CollisionFlag.LOC or CollisionFlag.GROUND_DECOR
        val CARDINALS = listOf(0 to 1, 0 to -1, 1 to 0, -1 to 0)
    }
}
