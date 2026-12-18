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
 * agility.tsv rows of the Morytania / Kharidian Desert / Varlamore cluster:
 * - Nemus Retreat rocks (Wiki "Rocks (Nemus Retreat)": 41 Agility, 9.5 xp, id 56994): the climb
 *   lands on the far tile (Shortest Path agility_shortcuts.tsv 1391,3323 <-> 1396,3323) with the
 *   Wiki's 9.5 xp, and the level check refuses at 40.
 * No row of the cluster has a quest gate or a Wiki failure, so there is no gate refusal and no
 * forced fail.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MorytaniaShortcutsTest {
    @Test
    fun GameTestState.`nemus retreat rocks climb to the far side with the wiki xp`() =
        runGameTest(Agility::class) {
            player.stats[stats.agility] = 41
            player.placeAt(WEST_SIDE)
            val xp = player.statMap.getFineXP(stats.agility)
            player.opLoc1(placeRocks())
            // The xp comes after the move's delay and the landing: wait for it, not the coords.
            advanceUntil({ player.statMap.getFineXP(stats.agility) != xp }, timeoutTicks = 16) {
                "no xp (at ${player.coords})"
            }
            assertEquals(EAST_SIDE, player.coords, "not on the far side")
            assertEquals(XP_FINE, player.statMap.getFineXP(stats.agility) - xp, "Wiki: 9.5 xp")
        }

    @Test
    fun GameTestState.`nemus retreat rocks refuse below 41 agility`() =
        runGameTest(Agility::class) {
            player.stats[stats.agility] = 40
            player.placeAt(WEST_SIDE)
            player.opLoc1(placeRocks())
            // advance() clears captured messages before each tick: stop on the tick that sends it.
            advanceUntil({ LEVEL_REFUSAL in messages() }, timeoutTicks = 6)
            advance(4)
            assertEquals(WEST_SIDE, player.coords, "climbed without the level")
        }

    private fun GameTestScope.messages(): List<String> =
        client.filterIsInstance<MessageGame>().map { it.message }

    /** av_scramble_1 at 1392,3323 (cache map: ground decor, angle 1). */
    private fun GameTestScope.placeRocks(): BoundLocInfo =
        placeMapLoc(
            ROCKS,
            locTypes[AgilityLocs.byName.getValue("av_scramble_1")],
            shape = LocShape.GroundDecor,
            angle = LocAngle.North,
        )

    private companion object {
        /** Shortest Path agility_shortcuts.tsv: 56994 1391,3323 <-> 1396,3323. */
        val WEST_SIDE = CoordGrid(1391, 3323, 0)
        val EAST_SIDE = CoordGrid(1396, 3323, 0)
        val ROCKS = CoordGrid(1392, 3323, 0)
        const val XP_FINE = 95
        const val LEVEL_REFUSAL = "You need an Agility level of 41 to use this shortcut."
    }
}
