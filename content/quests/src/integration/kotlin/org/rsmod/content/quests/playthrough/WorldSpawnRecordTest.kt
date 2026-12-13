package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.map.CoordGrid

/** Stage-visibility's world-spawn record (Heroes' Quest 1: grubor and trobert share a tile). No game needed. */
class WorldSpawnRecordTest {
    private val tile = CoordGrid(2807, 3174, 0)
    private val grubor = SpawnSeen("grubor(1)", 1, 1)
    private val trobert = SpawnSeen("trobert(2)", 2, 2)

    @Test
    fun `must-fail - two npc types on one tile are both recorded`() {
        val spawns = HashMap<SpawnKey, SpawnSeen>()
        recordWorldSpawn(spawns, tile, grubor)
        recordWorldSpawn(spawns, tile, trobert)
        assertEquals(setOf(grubor, trobert), spawns.values.toSet())
    }

    @Test
    fun `pass - the same type seen twice on a tile is one record`() {
        val spawns = HashMap<SpawnKey, SpawnSeen>()
        recordWorldSpawn(spawns, tile, grubor)
        recordWorldSpawn(spawns, tile, grubor)
        assertEquals(1, spawns.size)
        assertTrue(spawns.values.single() == grubor)
    }
}
