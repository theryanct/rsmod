package org.rsmod.content.quests.grandmuseum

import net.rsprot.protocol.game.outgoing.interfaces.IfSetText
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.type.interf.InterfaceType
import org.rsmod.map.CoordGrid

/**
 * The Grand Museum's displays (map square 6705): Inspect opens `fortis_museum` with the display's
 * info card, verbatim from its OSRS Wiki Transcript page. The two "Empty display" locs (52697, the
 * Knight of Varlamore armour; 52706, the Tempestus model) share a name, so each one must show its own
 * card and not the other's.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GrandMuseumDisplaysTest {
    @Test
    fun GameTestState.`inspecting a display shows its Wiki info card`() =
        runGameTest(GrandMuseumDisplays::class) {
            val museum = cacheTypes.interfaces.values.first { it.internalName == "fortis_museum" }
            var at = START
            for ((name, expected, other) in CASES) {
                val texts = inspect(name, at, museum)
                assertTrue(expected in texts) { "$name: expected card not shown; got $texts" }
                if (other != null) {
                    assertTrue(other !in texts) { "$name showed another display's card: $texts" }
                }
                at = at.translateX(8)
            }
        }

    /** Ops [name] placed at [at] from the tile south of it; the texts sent and the modal check. */
    private fun GameTestScope.inspect(name: String, at: CoordGrid, museum: InterfaceType): List<String> {
        val type = findLocTypes { it.internalName == name }.first()
        allocZoneCollision(at)
        allocZoneCollision(at.translateZ(-1))
        val loc = placeMapLoc(at, type)
        player.teleport(at.translateZ(-1))
        advance()
        client.clearOutgoing()
        player.opLoc1(loc)
        val texts = mutableListOf<String>()
        repeat(5) {
            advance()
            texts += client.mapOf<IfSetText, String> { it.text }
            client.clearOutgoing()
        }
        assertTrue(player.ui.containsModal(museum)) { "$name: fortis_museum is not open; texts $texts" }
        return texts
    }

    private companion object {
        val START = CoordGrid(1700, 3150, 0)

        /** Wiki: Transcript:Empty Display (Knight of Varlamore Armour), paragraphs joined by <br><br>. */
        const val ARMOUR =
            "The armour normally displayed here is currently being cleaned.<br><br>" +
                "The Knights of Varlamore were founded by King Mezpah after his ascension to the throne. " +
                "These knights are selected by either the kingdom's ruler or their heir, with any citizen of " +
                "Varlamore having the ability to become one.<br><br>" +
                "Knights of Varlamore can serve in a variety of duties across the kingdom and are granted a set " +
                "of prestigious armour like that shown here."

        /** Wiki: Transcript:Empty display (Tempestus Model). */
        const val TEMPESTUS =
            "The model normally displayed here is currently being cleaned.<br><br>" +
                "100 years after the founding of Fortis, it was decreed that a second settlement be built to " +
                "address issues caused by the fast growing population. At the time, the islands of Tempest Bay " +
                "were not considered a strong contender due to the unstable ground and the presence of a band " +
                "of hill giants. However, the unlikely defeat of the giants ultimately led to the construnction " +
                "of Tempestus. The model here shows the city as it exists today."

        /** Wiki: Transcript:Statue of Taur. */
        const val TAUR = "This statue depicts the legendary hero Taur, sometimes known as the Young Bull."

        /** Wiki: Transcript:Fang of the Colossal Wyrm. */
        const val WYRM_FANG =
            "On display here is a fang from the Colossal Wyrm. The wyrm is believed to have originated from " +
                "deep within the Hailstorm Mountains, but for unknown reasons, it travelled to the Avium " +
                "Savannah around 200 years ago. The wyrm terrorised the region for many moons before warriors " +
                "from across the kingdom finally banded together to defeat it."

        val CASES =
            listOf(
                Triple("civitas_museum_display_armour", ARMOUR, TEMPESTUS),
                Triple("civitas_museum_display_tempestus", TEMPESTUS, ARMOUR),
                Triple("civitas_museum_statue_taur", TAUR, null),
                Triple("civitas_museum_display_wyrm_fang", WYRM_FANG, null),
            )
    }
}
