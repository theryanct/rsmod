package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.map.CoordGrid

/**
 * Every Neypotzli passage (generic-locs loc_transports.tsv and loc_transports_hand.tsv, the pmoon_telebox rows) clicked
 * as a player clicks it, on the real map with every live script: from the tile a player stands on beside it (where the
 * passage back lands them), Pass-through, landing where its rows say. The row that serves a click is the one whose
 * origin is nearest the player, so this is the one a player gets. generic-locs NeypotzliRouteTest walks the map between
 * them.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class NeypotzliPassagesTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - every neypotzli passage takes a player from beside it to its landing`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                // The passages themselves, not Perilous Moons' doors (PerilousMoonsPassagesPlaythroughTest has those).
                server("quest gates off") { it.setFeature(Feature.QuestGates, false) }
                for (p in PASSAGES) {
                    standAt(p.stand, teleport = true)
                    locOp(p.loc, OP, near = p.at, radius = 0)
                    expectNear(p.land, radius = 0, walkable = true)
                }
            }
        )
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    /** A passage [loc] at [at], clicked from [stand], lands on [land]. */
    internal data class Passage(val loc: String, val at: CoordGrid, val stand: CoordGrid, val land: CoordGrid)

    internal companion object {
        const val OP = "Pass-through"
        const val BOX = "pmoon_telebox"
        const val DIAGONAL = "pmoon_telebox_diagonal"
        const val BIG = "pmoon_telebox_3x3"
        const val CAVE = "pmoon_telebox_cave"

        private fun c(x: Int, z: Int, level: Int = 0) = CoordGrid(x, z, level)

        /**
         * Each passage on the cache map, its stand tile (the landing of the passage back) and its landing; the
         * landings are the rows' (the Shortest Path table's, but the Eclipse antechamber's pair).
         */
        val PASSAGES =
            listOf(
                // Surface <-> Cam Torum's gate.
                Passage(BOX, c(1435, 3129), c(1435, 3128), c(1439, 9509, 1)),
                Passage(BOX, c(1439, 9507, 1), c(1439, 9509, 1), c(1435, 3128)),
                // Cam Torum's north end <-> the ruins.
                Passage(BOX, c(1439, 9600, 1), c(1439, 9599, 1), c(1440, 9615, 1)),
                Passage(BIG, c(1439, 9612, 1), c(1440, 9615, 1), c(1439, 9599, 1)),
                // The ruins' corners <-> the caverns.
                Passage(DIAGONAL, c(1421, 9613, 1), c(1423, 9615, 1), c(1388, 9575)),
                Passage(BOX, c(1388, 9576), c(1388, 9575), c(1423, 9615, 1)),
                Passage(DIAGONAL, c(1421, 9650, 1), c(1423, 9649, 1), c(1403, 9717)),
                Passage(BOX, c(1404, 9716), c(1403, 9717), c(1423, 9649, 1)),
                Passage(DIAGONAL, c(1458, 9650, 1), c(1457, 9649, 1), c(1481, 9669)),
                Passage(BOX, c(1480, 9667), c(1481, 9669), c(1457, 9649, 1)),
                // The caverns between each other and the Ancient Shrine.
                Passage(BOX, c(1345, 9590), c(1347, 9590), c(1374, 9667)),
                Passage(BIG, c(1373, 9664), c(1374, 9667), c(1347, 9590)),
                Passage(CAVE, c(1521, 9720), c(1522, 9719), c(1390, 9676)),
                Passage(CAVE, c(1389, 9674), c(1390, 9676), c(1522, 9719)),
                Passage(BIG, c(1527, 9670), c(1526, 9671), c(1513, 9596)),
                Passage(BIG, c(1512, 9597), c(1513, 9596), c(1526, 9671)),
                Passage(BIG, c(1512, 9560), c(1513, 9563), c(1355, 9538)),
                Passage(BOX, c(1354, 9536), c(1355, 9538), c(1513, 9563)),
                Passage(BOX, c(1356, 9536), c(1355, 9538), c(1513, 9563)),
                // The caverns <-> the Moons' antechambers: Blood, Blue, Eclipse.
                Passage(BOX, c(1388, 9589), c(1387, 9591), c(1418, 9632)),
                Passage(BOX, c(1388, 9591), c(1387, 9591), c(1418, 9632)),
                Passage(BIG, c(1419, 9631), c(1418, 9632), c(1387, 9591)),
                Passage(BIG, c(1404, 9703), c(1403, 9704), c(1440, 9653)),
                Passage(BIG, c(1439, 9650), c(1440, 9653), c(1403, 9704)),
                Passage(BOX, c(1509, 9673), c(1510, 9675), c(1461, 9632)),
                Passage(BIG, c(1458, 9631), c(1461, 9632), c(1510, 9675)),
            )
    }
}
