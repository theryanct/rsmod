package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.content.travel.desert.ShantayNames
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The strict planner's Shantay gate edge (the way south into the desert, ShantayPass.kt): the
 * northbound rows of `loc_transports.tsv` reversed, planned only while a Shantay pass is held.
 * The crossing itself runs through the real ShantayPass op, so a broken op still fails strict.
 */
class StrictShantayGateTest {
    private val doorwayId = 4031 // loc.sym: shantay_pass_henge_doorway

    private fun gateEdges() =
        TransportGraph(CollisionFlagMap()) { id -> if (id == doorwayId) ShantayNames.DOORWAY else null }
            .edges
            .filterIsInstance<TransportEdge.Loc>()
            .filter { it.locId == doorwayId }

    @Test
    fun `the southbound gate edge is refused without a pass and planned with one`() {
        val south = gateEdges().filter { it.requires != null }
        assertTrue(south.isNotEmpty(), "no southbound Shantay gate edge was derived")
        for (edge in south) {
            assertEquals(ShantayNames.PASS, edge.requires)
            val north = gateEdges().filter { it.requires == null }
            assertTrue(north.any { it.origin == edge.dest && it.dest == edge.origin && it.op == edge.op }, "${edge.desc} is not a northbound row reversed")
            assertTrue(edge.dest.z < edge.origin.z, "${edge.desc} does not go south")
            assertFalse(edge.usableWith(emptySet()), "${edge.desc} planned without a pass")
            assertFalse(edge.usableWith(setOf("coins")), "${edge.desc} planned without a pass")
            assertTrue(edge.usableWith(setOf(ShantayNames.PASS)), "${edge.desc} refused with a pass")
        }
    }

    @Test
    fun `the northbound rows stay free`() {
        val north = gateEdges().filter { it.requires == null }
        assertTrue(north.isNotEmpty())
        for (edge in north) assertTrue(edge.usableWith(emptySet()))
    }
}
