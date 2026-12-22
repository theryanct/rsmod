package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The strict planner plans a teleport only from where the server allows it
 * (TeleportJewelleryScript: "You can't use this teleport after level N Wilderness."): Ring of
 * dueling and the standard spells up to level 20, Amulet of glory up to 30 (jewellery.tsv
 * max_wilderness_level). Curse of the Empty Lord's strict run had the planner rub a Ring of
 * dueling at level 23 and the server rightly refuse it.
 */
class StrictWildernessTeleportTest {
    private val teleports = TransportGraph(CollisionFlagMap()).teleports

    /** A tile at Wilderness [level] (surface, x 3100): z = 3520 + (level - 1) * 8. */
    private fun atLevel(level: Int) = CoordGrid(3100, 3520 + (level - 1) * 8, 0)

    private fun edge(prefix: String): TeleportEdge =
        teleports.firstOrNull { it.name.startsWith(prefix) } ?: error("no teleport edge named $prefix*: ${teleports.map { it.name }}")

    @Test
    fun `the level tiles read as the server reads them`() {
        assertEquals(0, TransportGraph.wildernessLevel(CoordGrid(3100, 3519, 0)))
        assertEquals(20, TransportGraph.wildernessLevel(atLevel(20)))
        assertEquals(20, TransportGraph.wildernessLevel(CoordGrid(3100, 3679, 0)))
        assertEquals(21, TransportGraph.wildernessLevel(CoordGrid(3100, 3680, 0)))
        assertEquals(0, TransportGraph.wildernessLevel(CoordGrid(2943, 3700, 0)))
    }

    @Test
    fun `ring of dueling works at level 20 and not at 21`() {
        val ring = edge("Ring of dueling")
        assertEquals(20, ring.maxWilderness)
        assertTrue(ring.usableFrom(atLevel(20)), "${ring.desc} refused at level 20")
        assertTrue(ring.usableFrom(CoordGrid(3100, 3679, 0)), "${ring.desc} refused on level 20's last row")
        assertFalse(ring.usableFrom(atLevel(21)), "${ring.desc} planned at level 21")
    }

    @Test
    fun `a standard spell works at level 20 and not at 21`() {
        val spell = teleports.first { it.component != null }
        assertTrue(spell.usableFrom(atLevel(20)), "${spell.desc} refused at level 20")
        assertFalse(spell.usableFrom(atLevel(21)), "${spell.desc} planned at level 21")
    }

    @Test
    fun `amulet of glory works at level 30 and not at 31`() {
        val glory = edge("Amulet of glory")
        assertEquals(30, glory.maxWilderness)
        assertTrue(glory.usableFrom(atLevel(30)), "${glory.desc} refused at level 30")
        assertTrue(glory.usableFrom(CoordGrid(3100, 3759, 0)), "${glory.desc} refused on level 30's last row")
        assertFalse(glory.usableFrom(atLevel(31)), "${glory.desc} planned at level 31")
    }

    @Test
    fun `every teleport works outside the Wilderness`() {
        for (t in teleports) assertTrue(t.usableFrom(CoordGrid(3222, 3218, 0)), "${t.desc} refused in Lumbridge")
    }
}
