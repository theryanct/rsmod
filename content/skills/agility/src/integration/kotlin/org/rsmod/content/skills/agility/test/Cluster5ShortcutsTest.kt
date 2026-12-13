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
 * agility.tsv rows of cluster 5 (Trollheim, Fossil Island, Kourend, Varlamore, Karamja):
 * - Trollheim very easy rocks (Wiki "Rocks (Trollheim very easy)": 15 Agility, 1 xp, id 3803):
 *   the climb lands on the far tile (Shortest Path agility_shortcuts.tsv 2886,3683 <-> 2884,3683)
 *   with the Wiki's 1 xp, and the level check refuses at 14.
 * No row of the cluster has a quest gate or failure columns (the Trollheim page gives fail damage
 * but no chance), so there is no gate refusal and no forced fail.
 */
@Execution(ExecutionMode.SAME_THREAD)
class Cluster5ShortcutsTest {
    @Test
    fun GameTestState.`trollheim very easy rocks climb to the far side with the wiki xp`() =
        runGameTest(Agility::class) {
            player.stats[stats.agility] = 15
            player.placeAt(EAST_SIDE)
            val xp = player.statMap.getFineXP(stats.agility)
            player.opLoc1(placeRocks())
            // The xp comes after the move's delay and the landing: wait for it, not the coords.
            advanceUntil({ player.statMap.getFineXP(stats.agility) != xp }, timeoutTicks = 16) {
                "no xp (at ${player.coords})"
            }
            assertEquals(WEST_SIDE, player.coords, "not on the far side")
            assertEquals(XP_FINE, player.statMap.getFineXP(stats.agility) - xp, "Wiki: 1 xp")
        }

    @Test
    fun GameTestState.`trollheim very easy rocks refuse below 15 agility`() =
        runGameTest(Agility::class) {
            player.stats[stats.agility] = 14
            player.placeAt(EAST_SIDE)
            player.opLoc1(placeRocks())
            // advance() clears captured messages before each tick: stop on the tick that sends it.
            advanceUntil({ LEVEL_REFUSAL in messages() }, timeoutTicks = 6)
            advance(4)
            assertEquals(EAST_SIDE, player.coords, "climbed without the level")
        }

    /**
     * The page's second pair (Wiki map pin 2888,3661; cache map 3803 at 2888,3661 and 3804 at
     * 2887,3661, rotation 2), Shortest Path transports.tsv 2888,3662 <-> 2888,3660 and 2887,3662 <->
     * 2887,3660. Before their rows, the Agility binding answered "Nothing interesting happens." here
     * and broke the generic transports (MyArm strict route).
     */
    @Test
    fun GameTestState.`trollheim very easy rocks second pair 3804 climbs south with the wiki xp`() =
        runGameTest(Agility::class) { climbSecondPair("troll_mountain_shortcut_climbingrocks2", 2887) }

    @Test
    fun GameTestState.`trollheim very easy rocks second pair 3803 climbs south with the wiki xp`() =
        runGameTest(Agility::class) { climbSecondPair("troll_mountain_shortcut_climbingrocks1", 2888) }

    private fun GameTestScope.climbSecondPair(name: String, x: Int) {
        val north = CoordGrid(x, 3662, 0)
        val south = CoordGrid(x, 3660, 0)
        player.stats[stats.agility] = 15
        player.placeAt(north)
        val xp = player.statMap.getFineXP(stats.agility)
        player.opLoc1(
            placeMapLoc(
                CoordGrid(x, 3661, 0),
                locTypes[AgilityLocs.byName.getValue(name)],
                shape = LocShape.GroundDecor,
                angle = LocAngle.East,
            )
        )
        advanceUntil({ player.statMap.getFineXP(stats.agility) != xp }, timeoutTicks = 16) {
            "no xp (at ${player.coords}; messages ${messages()})"
        }
        assertEquals(south, player.coords, "not on the far side")
        assertEquals(XP_FINE, player.statMap.getFineXP(stats.agility) - xp, "Wiki: 1 xp")
    }

    private fun GameTestScope.messages(): List<String> =
        client.filterIsInstance<MessageGame>().map { it.message }

    /** troll_mountain_shortcut_climbingrocks1 at 2885,3683 (cache map: ground decor, angle 0). */
    private fun GameTestScope.placeRocks(): BoundLocInfo =
        placeMapLoc(
            ROCKS,
            locTypes[AgilityLocs.byName.getValue("troll_mountain_shortcut_climbingrocks1")],
            shape = LocShape.GroundDecor,
            angle = LocAngle.West,
        )

    private companion object {
        /** Shortest Path agility_shortcuts.tsv: 3803 2886,3683 <-> 2884,3683. */
        val EAST_SIDE = CoordGrid(2886, 3683, 0)
        val WEST_SIDE = CoordGrid(2884, 3683, 0)
        val ROCKS = CoordGrid(2885, 3683, 0)
        const val XP_FINE = 10
        const val LEVEL_REFUSAL = "You need an Agility level of 15 to use this shortcut."
    }
}
