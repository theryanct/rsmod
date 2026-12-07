package org.rsmod.content.areas.misc.brimhavendungeon

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * BrimhavenDungeon's fixed tiles on the booted server's real map (a test scope's own map starts
 * empty): the op-less entrance tree [openEntrance] swaps sits where the script looks; the dungeon
 * landing, both ends of the lava stepping stones and every vine's two sides are walkable.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BrimhavenDungeonMapTest {
    @Test
    fun GameTestState.`the entrance, landing, stones and vines sit where the script expects`() =
        runAdvancedGameTest { advanced ->
            val real = advanced.readOnly.collision
            val bad = ArrayList<String>()
            if (advanced.readOnly.locRegistry.findType(BrimhavenDungeon.ENTRANCE, DUNGEON_TREE_CLOSED) == null) {
                bad += "no dungeon_tree_closed at ${BrimhavenDungeon.ENTRANCE}"
            }
            val tiles =
                listOf(
                    "landing" to BrimhavenDungeon.DUNGEON_LANDING,
                    "stones north" to BrimhavenDungeon.STONE_PATH.first(),
                    "stones south" to BrimhavenDungeon.STONE_PATH.last(),
                ) + VINE_SIDES.map { "vine side" to it }
            for ((what, c) in tiles) if (!walkable(real, c)) bad += "$what $c is not walkable"
            check(bad.isEmpty()) { bad.joinToString("\n") }
        }

    private fun walkable(map: CollisionFlagMap, c: CoordGrid): Boolean =
        map.isZoneAllocated(c.x, c.z, c.level) && map[c.x, c.z, c.level] and BLOCKING == 0

    private companion object {
        /** Cache loc id of `dungeon_tree_closed`. */
        const val DUNGEON_TREE_CLOSED = 20877
        /** BrimhavenDungeon.VINES' inner/outer tiles (loc_transports.tsv rows). */
        val VINE_SIDES =
            listOf(
                CoordGrid(2689, 9564, 0), CoordGrid(2691, 9564, 0),
                CoordGrid(2683, 9570, 0), CoordGrid(2683, 9568, 0),
                CoordGrid(2674, 9499, 0), CoordGrid(2672, 9499, 0),
                CoordGrid(2676, 9479, 0), CoordGrid(2674, 9479, 0),
                CoordGrid(2695, 9482, 0), CoordGrid(2693, 9482, 0),
            )
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
