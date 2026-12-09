package org.rsmod.api.cache.map

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.cache.map.tile.MapTileSimpleDefinition
import org.rsmod.map.square.MapSquareKey
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * LINK_BELOW ("bridge") follows the client's scene loader: only the level-1 tile's flag moves the
 * x/z column down a level; a tile's own flag on level 0, 2 or 3 does nothing.
 */
class GameMapLinkBelowTest {
    private val square = MapSquareKey(50, 50)
    private val baseX = square.x * 64
    private val baseZ = square.z * 64

    @Test
    fun `a level-1 bridge tile lands on level 0 and the ground under it is dropped`() {
        val def = MapTileSimpleDefinition()
        // Water under the bridge (blocked), the bridge deck walkable but roofed to show it decoded.
        def[10, 10, 0] = MapTileSimpleDefinition.BLOCK_MAP_SQUARE
        def[10, 10, 1] = MapTileSimpleDefinition.LINK_BELOW or MapTileSimpleDefinition.REMOVE_ROOFS
        def[10, 10, 2] = MapTileSimpleDefinition.BLOCK_MAP_SQUARE
        assertEquals(-1, GameMapDecoder.resolveLevel(def, 10, 10, 0))
        assertEquals(0, GameMapDecoder.resolveLevel(def, 10, 10, 1))
        assertEquals(1, GameMapDecoder.resolveLevel(def, 10, 10, 2))

        val collision = CollisionFlagMap()
        GameMapDecoder.putMaps(collision, square, def)
        val x = baseX + 10
        val z = baseZ + 10
        assertEquals(0, collision[x, z, 0] and CollisionFlag.BLOCK_WALK, "the deck is walkable")
        assertTrue(collision[x, z, 0] and CollisionFlag.ROOF != 0, "the deck's own flags land on 0")
        assertTrue(collision[x, z, 1] and CollisionFlag.BLOCK_WALK != 0, "level 2 shifts to level 1")
    }

    @Test
    fun `a tile's own LINK_BELOW flag off level 1 is ignored`() {
        val def = MapTileSimpleDefinition()
        // Barrows tunnels: every level-0 tile carries the flag; walls are blocked, floors not.
        def[20, 20, 0] = MapTileSimpleDefinition.LINK_BELOW or MapTileSimpleDefinition.BLOCK_MAP_SQUARE
        def[21, 20, 0] = MapTileSimpleDefinition.LINK_BELOW or MapTileSimpleDefinition.REMOVE_ROOFS
        def[22, 20, 2] = MapTileSimpleDefinition.LINK_BELOW or MapTileSimpleDefinition.BLOCK_MAP_SQUARE
        assertEquals(0, GameMapDecoder.resolveLevel(def, 20, 20, 0))
        assertEquals(2, GameMapDecoder.resolveLevel(def, 22, 20, 2))

        val collision = CollisionFlagMap()
        GameMapDecoder.putMaps(collision, square, def)
        assertTrue(collision.isZoneAllocated(baseX + 20, baseZ + 20, 0))
        assertTrue(collision[baseX + 20, baseZ + 20, 0] and CollisionFlag.BLOCK_WALK != 0)
        assertEquals(0, collision[baseX + 21, baseZ + 20, 0] and CollisionFlag.BLOCK_WALK)
        assertTrue(collision[baseX + 22, baseZ + 20, 2] and CollisionFlag.BLOCK_WALK != 0)
        assertFalse(collision.isZoneAllocated(baseX + 22, baseZ + 20, 1))
    }
}
