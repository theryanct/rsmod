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
 * Taverley Dungeon rocks (Wiki "Rocks (Taverley Dungeon)": 70 Agility, 0 xp, id 154 Jump-up), an
 * agility.tsv row of the Asgarnia cluster: the jump lands on the upper plane's far tile (Shortest
 * Path agility_shortcuts.tsv 2886,9823,0 -> 2888,9823,1) with the Wiki's 0 xp, and the level check
 * refuses at 69. No Asgarnia row has a Wiki failure, so there is no forced fail.
 */
@Execution(ExecutionMode.SAME_THREAD)
class AsgarniaShortcutsTest {
    @Test
    fun GameTestState.`taverley rocks jump up to the far side with the wiki xp`() =
        runGameTest(Agility::class) {
            player.stats[stats.agility] = 70
            player.placeAt(BOTTOM)
            val xp = player.statMap.getFineXP(stats.agility)
            player.opLoc1(placeRocks())
            advanceUntil({ player.coords == TOP }, timeoutTicks = 12) {
                "not on the far side (at ${player.coords})"
            }
            advance(2)
            assertEquals(TOP, player.coords, "moved off the landing")
            assertEquals(xp, player.statMap.getFineXP(stats.agility), "Wiki: 0 xp")
        }

    @Test
    fun GameTestState.`taverley rocks refuse below 70 agility`() =
        runGameTest(Agility::class) {
            player.stats[stats.agility] = 69
            player.placeAt(BOTTOM)
            player.opLoc1(placeRocks())
            // advance() clears captured messages before each tick: stop on the tick that sends it.
            advanceUntil({ REFUSAL in messages() }, timeoutTicks = 6)
            advance(4)
            assertEquals(BOTTOM.level, player.coords.level, "jumped up without the level")
        }

    private fun GameTestScope.messages(): List<String> =
        client.filterIsInstance<MessageGame>().map { it.message }

    /** taverley_dragon_jumpup at 2887,9823,0 (cache map: centrepiece, angle 1). */
    private fun GameTestScope.placeRocks(): BoundLocInfo =
        placeMapLoc(
            ROCKS,
            locTypes[AgilityLocs.byName.getValue("taverley_dragon_jumpup")],
            shape = LocShape.CentrepieceStraight,
            angle = LocAngle.North,
        )

    private companion object {
        /** Shortest Path agility_shortcuts.tsv: 154 2886,9823,0 -> 2888,9823,1 (agility.tsv sides). */
        val BOTTOM = CoordGrid(2886, 9823, 0)
        val TOP = CoordGrid(2888, 9823, 1)
        val ROCKS = CoordGrid(2887, 9823, 0)
        const val REFUSAL = "You need an Agility level of 70 to use this shortcut."
    }
}
