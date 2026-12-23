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
 * Forthos Dungeon strange floor (Wiki "Strange floor (Forthos Dungeon)": 63 Agility, 10 xp, id
 * 34834 Jump-over), the agility.tsv row: the jump crosses north-south between the walls on the
 * hole's east and west edges (cache map: 1819,9946 east edge, 1821,9946 west edge) with the Wiki's
 * 10 xp each way, and the level check refuses at 62. The Wiki's failure has no chance, so none here.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ForthosFloorShortcutTest {
    @Test
    fun GameTestState.`strange floor jumps over both ways with the wiki xp`() =
        runGameTest(Agility::class) {
            player.stats[stats.agility] = 63
            val floor = placeFloor()
            player.placeAt(SOUTH)
            val xp = player.statMap.getFineXP(stats.agility)
            player.opLoc1(floor)
            // The xp is paid as the jump ends, not on the landing tile's first tick (CI 51187674076).
            advanceUntil({ player.statMap.getFineXP(stats.agility) == xp + XP_FINE }, timeoutTicks = 12) {
                "Wiki: 10 xp; xp ${player.statMap.getFineXP(stats.agility) - xp} fine, at ${player.coords}"
            }
            assertEquals(NORTH, player.coords, "not on the north side")
            advance(2)
            assertEquals(NORTH, player.coords, "moved off the landing")
            assertEquals(xp + XP_FINE, player.statMap.getFineXP(stats.agility), "Wiki: 10 xp, once")
            player.opLoc1(floor)
            // The xp is paid as the jump back ends (CI 51185429587: stopping at the south tile alone was too early).
            advanceUntil({ player.statMap.getFineXP(stats.agility) == xp + 2 * XP_FINE }, timeoutTicks = 12) {
                "Wiki: 10 xp back; xp ${player.statMap.getFineXP(stats.agility) - xp} fine, at ${player.coords}"
            }
            assertEquals(SOUTH, player.coords, "not back on the south side")
        }

    @Test
    fun GameTestState.`strange floor refuses below 63 agility`() =
        runGameTest(Agility::class) {
            player.stats[stats.agility] = 62
            val floor = placeFloor()
            player.placeAt(SOUTH)
            player.opLoc1(floor)
            // advance() clears captured messages before each tick: stop on the tick that sends it.
            advanceUntil({ REFUSAL in messages() }, timeoutTicks = 6)
            advance(4)
            assertEquals(SOUTH, player.coords, "jumped over without the level")
        }

    private fun GameTestScope.messages(): List<String> =
        client.filterIsInstance<MessageGame>().map { it.message }

    /** hosdun_agility_shortcut at 1820,9946,0 (cache map: shape 10, angle 0). */
    private fun GameTestScope.placeFloor(): BoundLocInfo =
        placeMapLoc(
            FLOOR,
            locTypes[AgilityLocs.byName.getValue("hosdun_agility_shortcut")],
            shape = LocShape.CentrepieceStraight,
            angle = LocAngle.West,
        )

    private companion object {
        val SOUTH = CoordGrid(1820, 9945, 0)
        val NORTH = CoordGrid(1820, 9947, 0)
        val FLOOR = CoordGrid(1820, 9946, 0)
        /** 10 xp in fine xp (tenths). */
        const val XP_FINE = 100
        const val REFUSAL = "You need an Agility level of 63 to use this shortcut."
    }
}
