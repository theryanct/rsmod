package org.rsmod.content.skills.agility.test

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.skills.agility.Agility
import org.rsmod.content.skills.agility.AgilityLocs
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid

/**
 * Corsair Cove rocks (Wiki "Rocks (Corsair Cove)": 10 Agility, 1 xp, id 31757), an agility.tsv
 * row of the Kandarin cluster: the climb lands on the far tile (Shortest Path
 * agility_shortcuts.tsv 2546,2873 <-> 2546,2871) with the Wiki's 1 xp, and the level check refuses
 * at 9. No Kandarin row has a quest gate or a Wiki failure, so there is no gate refusal and no
 * forced fail.
 */
@Execution(ExecutionMode.SAME_THREAD)
class KandarinShortcutsTest {
    @Test
    fun GameTestState.`corsair cove rocks climb to the far side with the wiki xp`() =
        runGameTest(Agility::class) {
            player.stats[stats.agility] = 10
            player.placeAt(NORTH_SIDE)
            val xp = player.statMap.getFineXP(stats.agility)
            player.opLoc1(placeRocks())
            // The xp comes after the exactmove's delay and the landing: wait for it, not the coords.
            advanceUntil({ player.statMap.getFineXP(stats.agility) != xp }, timeoutTicks = 12) {
                "no xp (at ${player.coords})"
            }
            assertEquals(SOUTH_SIDE, player.coords, "not on the far side")
            assertEquals(XP_FINE, player.statMap.getFineXP(stats.agility) - xp, "Wiki: 1 xp")
        }

    @Test
    fun GameTestState.`corsair cove rocks refuse below 10 agility`() =
        runGameTest(Agility::class) {
            player.stats[stats.agility] = 9
            player.placeAt(NORTH_SIDE)
            player.opLoc1(placeRocks())
            // advance() clears captured messages before each tick: stop on the tick that sends it.
            advanceUntil({ REFUSAL in messages() }, timeoutTicks = 6)
            advance(4)
            assertEquals(NORTH_SIDE, player.coords, "climbed without the level")
        }

    private fun GameTestScope.messages(): List<String> =
        client.filterIsInstance<MessageGame>().map { it.message }

    /** ds2_corsair_cove_shortcut at 2546,2872 (cache map: centrepiece, angle 2). */
    private fun GameTestScope.placeRocks(): BoundLocInfo =
        placeMapLoc(
            ROCKS,
            locTypes[AgilityLocs.byName.getValue("ds2_corsair_cove_shortcut")],
            shape = LocShape.CentrepieceStraight,
            angle = LocAngle.East,
        )

    private companion object {
        /** Shortest Path agility_shortcuts.tsv: 31757 2546,2873 <-> 2546,2871 (agility.tsv sides). */
        val NORTH_SIDE = CoordGrid(2546, 2873, 0)
        val SOUTH_SIDE = CoordGrid(2546, 2871, 0)
        val ROCKS = CoordGrid(2546, 2872, 0)
        const val XP_FINE = 10
        const val REFUSAL = "You need an Agility level of 10 to use this shortcut."
    }
}
