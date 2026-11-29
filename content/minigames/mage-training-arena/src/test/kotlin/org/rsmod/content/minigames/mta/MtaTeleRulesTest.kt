package org.rsmod.content.minigames.mta

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.content.minigames.mta.MtaTeleDir
import org.rsmod.content.minigames.mta.MtaTeleRules
import org.rsmod.map.CoordGrid

/** The Telekinetic Theatre's maze table against the Wiki (cast counts, pads, the reward rule). */
class MtaTeleRulesTest {
    @Test
    fun `every start solves in the wiki cast counts`() {
        val casts = MtaTeleRules.MAZES.map { MtaTeleRules.fewestCasts(it) }
        // Mage Training Arena/Telekinetic Theatre: "Solutions" lists 7, 7, 7, 8, 8, 8, 9, 9, 10, 10.
        assertEquals(listOf(7, 7, 7, 8, 8, 8, 9, 9, 10, 10), casts.map { it ?: -1 }.sorted())
    }

    @Test
    fun `pads are on the floor's edge and starts are on the floor`() {
        for (maze in MtaTeleRules.MAZES) {
            val pad = maze.pad
            assertTrue(maze.contains(pad.x, pad.z) && pad.level == maze.level)
            assertTrue(pad.x == maze.x0 || pad.x == maze.x1 || pad.z == maze.z0 || pad.z == maze.z1)
            assertTrue(maze.contains(maze.start.x, maze.start.z) && maze.start.level == maze.level)
            assertTrue(!maze.contains(maze.mat.x, maze.mat.z) && maze.mat.level == maze.level)
        }
    }

    @Test
    fun `the side you stand on is the pull, corners pull nothing`() {
        val maze = MtaTeleRules.MAZES[0]
        assertEquals(MtaTeleDir.North, MtaTeleRules.side(maze, maze.x0 + 3, maze.z1 + 1))
        assertEquals(MtaTeleDir.South, MtaTeleRules.side(maze, maze.x0 + 3, maze.z0 - 1))
        assertEquals(MtaTeleDir.East, MtaTeleRules.side(maze, maze.x1 + 1, maze.z0 + 4))
        assertEquals(MtaTeleDir.West, MtaTeleRules.side(maze, maze.x0 - 1, maze.z0 + 4))
        assertNull(MtaTeleRules.side(maze, maze.x0 - 1, maze.z1 + 1))
        assertNull(MtaTeleRules.side(maze, maze.x1 + 1, maze.z0 - 1))
    }

    @Test
    fun `the statue slides until a wall`() {
        // Maze 0 (level 0, floor 3338..3347 x 9675..9684): the start (3343,9680) pulled north runs
        // up to the north wall, east to the east wall, and west not at all (a wall on its west side).
        val maze = MtaTeleRules.MAZES[0]
        assertEquals(CoordGrid(3343, 9684, 0), MtaTeleRules.slide(maze, maze.start, MtaTeleDir.North))
        assertEquals(CoordGrid(3347, 9680, 0), MtaTeleRules.slide(maze, maze.start, MtaTeleDir.East))
        assertEquals(maze.start, MtaTeleRules.slide(maze, maze.start, MtaTeleDir.West))
    }

    @Test
    fun `every fifth maze is the bonus`() {
        assertEquals(listOf(2, 2, 2, 2, 10), (1..5).map { MtaTeleRules.points(it) })
        assertEquals(listOf(250.0, 250.0, 250.0, 250.0, 1250.0), (1..5).map { MtaTeleRules.xp(it) })
    }
}
