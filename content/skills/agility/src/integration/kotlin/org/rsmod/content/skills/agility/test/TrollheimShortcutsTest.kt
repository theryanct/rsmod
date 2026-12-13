package org.rsmod.content.skills.agility.test

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.skills.agility.Agility
import org.rsmod.content.skills.agility.AgilityLocs
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid

/**
 * Trollheim easy cliffside rocks (Wiki "Rocks (Trollheim easy)": 41 Agility, 8 xp, success chart
 * low 170 / high 253, 1-4 damage on a fail), the agility.tsv row with Wiki failure: a crossing
 * lands on the far side with the xp, the level check refuses at 40, and a forced fail (the step
 * random pinned) hits for the pinned damage and leaves the player where they were, with no xp.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TrollheimShortcutsTest {
    @Test
    fun GameTestState.`easy rocks cross to the far side with the xp`() =
        runGameTest(Agility::class, PlayerHitScript::class) {
            player.stats[stats.agility] = 41
            player.placeAt(EAST_SIDE)
            val xp = player.statMap.getFineXP(stats.agility)
            // randomDouble() is the pin / 100: 0 passes the success roll.
            random.next = 0
            player.opLoc1(placeRock())
            // The xp comes after the exactmove's delay and the landing: wait for it, not the coords.
            advanceUntil({ player.statMap.getFineXP(stats.agility) != xp }, timeoutTicks = 12) {
                "no xp (at ${player.coords})"
            }
            assertEquals(WEST_SIDE, player.coords, "not on the far side")
            assertEquals(XP_FINE, player.statMap.getFineXP(stats.agility) - xp, "Wiki: 8 xp")
            assertFalse(random.pending, "the success roll was not taken")
        }

    @Test
    fun GameTestState.`easy rocks refuse below 41 agility`() =
        runGameTest(Agility::class, PlayerHitScript::class) {
            player.stats[stats.agility] = 40
            player.placeAt(EAST_SIDE)
            player.opLoc1(placeRock())
            // advance() clears captured messages before each tick: stop on the tick that sends it.
            advanceUntil({ REFUSAL in messages() }, timeoutTicks = 6)
            advance(4)
            assertEquals(EAST_SIDE, player.coords, "moved without the level")
        }

    @Test
    fun GameTestState.`a failed climb hits for the rolled damage and stays put`() =
        runGameTest(Agility::class, PlayerHitScript::class) {
            player.stats[stats.agility] = 41
            player.setBaseLevel(stats.hitpoints, 99)
            player.setCurrentLevel(stats.hitpoints, 99)
            player.placeAt(EAST_SIDE)
            val xp = player.statMap.getFineXP(stats.agility)
            // randomDouble() is the pin / 100: 1.0 fails any success chance; then the damage roll.
            random.next = 100
            random.then = DAMAGE
            player.opLoc1(placeRock())
            advanceUntil({ FAIL_MESSAGE in messages() }, timeoutTicks = 12)
            advanceUntil({ player.hitpoints == 99 - DAMAGE }, timeoutTicks = 4) {
                "hp ${player.hitpoints}, expected ${99 - DAMAGE}"
            }
            assertEquals(EAST_SIDE, player.coords, "a fail moved the player")
            assertEquals(xp, player.statMap.getFineXP(stats.agility), "xp on a fail")
            assertFalse(random.pending, "the pinned rolls were not taken")
        }

    private fun GameTestScope.messages(): List<String> =
        client.filterIsInstance<MessageGame>().map { it.message }

    /** asc_troll_mountain_climbrock_1 at 2871,3671 (cache map: ground decor, angle 2). */
    private fun GameTestScope.placeRock(): BoundLocInfo =
        placeMapLoc(
            ROCK,
            locTypes[AgilityLocs.byName.getValue("asc_troll_mountain_climbrock_1")],
            shape = LocShape.GroundDecor,
            angle = LocAngle.East,
        )

    private companion object {
        /** Shortest Path agility_shortcuts.tsv: 2872,3671 <-> 2869,3671 (agility.tsv sides). */
        val EAST_SIDE = CoordGrid(2872, 3671, 0)
        val WEST_SIDE = CoordGrid(2869, 3671, 0)
        val ROCK = CoordGrid(2871, 3671, 0)
        const val XP_FINE = 80
        const val DAMAGE = 3
        const val REFUSAL = "You need an Agility level of 41 to use this shortcut."
        const val FAIL_MESSAGE = "You slip and hurt yourself."
    }
}
