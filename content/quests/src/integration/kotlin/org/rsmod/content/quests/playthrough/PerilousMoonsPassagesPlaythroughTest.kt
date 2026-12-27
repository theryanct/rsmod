package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.locs.transports.TransportPassages
import org.rsmod.content.quests.perilousmoon.PerilousMoons
import org.rsmod.content.quests.perilousmoon.PerilousMoons.Companion.PERILOUS_MOONS
import org.rsmod.map.CoordGrid

/**
 * Perilous Moons' two stage moves on the Neypotzli passages (PmPassages, through generic-locs' TransportPassages),
 * strict, on the real map: through the surface passage 5 -> 6, through Cam Torum's north passage 7 -> 8, and nothing
 * else. Every Neypotzli passage ([NeypotzliPassagesTest.PASSAGES], one list) still lands where its row says at
 * stage 0, just below each move (4, 6), at it (5, 7), after it (8) and with the quest done; only those two rows have a
 * hook, so every other row is a passage without one. A player below 7 who logs in inside the ruins (the Moons'
 * safe_logout, 1441,9637,1) walks out to the surface through both passages. A relog keeps each moved stage.
 *
 * Same-thread and isolated: the quest framework's registries and TransportPassages are global.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class PerilousMoonsPassagesPlaythroughTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - every neypotzli passage at each stage, the stage moving only at 5 and 7`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class) {
                for (state in STATES) {
                    for (p in NeypotzliPassagesTest.PASSAGES) {
                        forceState(state)
                        standAt(p.stand, teleport = true)
                        locOp(p.loc, NeypotzliPassagesTest.OP, near = p.at, radius = 0)
                        expectNear(p.land, radius = 0, walkable = true)
                        expectState(expected(state, p.at))
                    }
                }
            }
        )
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    @Test
    fun GameTestState.`strict - the moves hold over a relog, and below 7 the way out from the ruins is open`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class) {
                forceState(PerilousMoons.CAM_TORUM)
                standAt(SURFACE_STAND, teleport = true)
                locOp(BOX, NeypotzliPassagesTest.OP, near = SURFACE, radius = 0)
                expectNear(GATE_LANDING, radius = 0, walkable = true)
                expectState(PerilousMoons.CAM_TORUM_2)
                relogHere()
                expectState(PerilousMoons.CAM_TORUM_2)
                forceState(PerilousMoons.TO_NEYPOTZLI)
                standAt(RUINS_STAND, teleport = true)
                locOp(BOX, NeypotzliPassagesTest.OP, near = RUINS, radius = 0)
                expectNear(RUINS_LANDING, radius = 0, walkable = true)
                expectState(PerilousMoons.MURALS)
                relogHere()
                expectState(PerilousMoons.MURALS)
                // Below 7, at stage 0 and at 6: logged in at the safe_logout tile, walked out through both passages.
                for (state in listOf(0, PerilousMoons.CAM_TORUM_2)) {
                    forceState(state)
                    standAt(SAFE_LOGOUT, teleport = true)
                    relogHere()
                    standAt(RUINS_LANDING)
                    locOp(BIG, NeypotzliPassagesTest.OP, near = RUINS_BACK, radius = 0)
                    expectNear(RUINS_STAND, radius = 0, walkable = true)
                    standAt(GATE_LANDING)
                    locOp(BOX, NeypotzliPassagesTest.OP, near = GATE_BACK, radius = 0)
                    expectNear(SURFACE_STAND, radius = 0, walkable = true)
                    expectState(state)
                }
            }
        )
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    @Test
    fun GameTestState.`a second hook on a row, or a hook on no row, stops boot with its coordinate`() {
        runPlaythrough(playthrough(PERILOUS_MOONS, PerilousMoons::class) { expectState(0) })
        val telebox = TELEBOX_ID
        val twice = assertThrows<IllegalArgumentException> {
            TransportPassages.register("another", telebox, SURFACE, arrived = {})
        }
        assertTrue(twice.message.orEmpty().contains(SURFACE.toString()), "message: ${twice.message}")
        val nowhere = CoordGrid(1435, 3130, 0)
        val none = assertThrows<IllegalArgumentException> {
            TransportPassages.register("another", telebox, nowhere, arrived = {})
        }
        assertTrue(none.message.orEmpty().contains(nowhere.toString()), "message: ${none.message}")
    }

    private companion object {
        const val BOX = "pmoon_telebox"
        const val BIG = "pmoon_telebox_3x3"
        /** pmoon_telebox's id, as loc_transports_hand.tsv's rows give it. */
        const val TELEBOX_ID = 51375

        val SURFACE = CoordGrid(1435, 3129, 0)
        val SURFACE_STAND = CoordGrid(1435, 3128, 0)
        val GATE_LANDING = CoordGrid(1439, 9509, 1)
        val GATE_BACK = CoordGrid(1439, 9507, 1)
        val RUINS = CoordGrid(1439, 9600, 1)
        val RUINS_STAND = CoordGrid(1439, 9599, 1)
        val RUINS_LANDING = CoordGrid(1440, 9615, 1)
        val RUINS_BACK = CoordGrid(1439, 9612, 1)
        val SAFE_LOGOUT = CoordGrid(1441, 9637, 1)

        /** Stage 0, just below each move, at each, after both, and the quest done. */
        val STATES =
            listOf(
                0,
                PerilousMoons.NAGUA_DEAD,
                PerilousMoons.CAM_TORUM,
                PerilousMoons.CAM_TORUM_2,
                PerilousMoons.TO_NEYPOTZLI,
                PerilousMoons.MURALS,
                PerilousMoons.COMPLETE,
            )

        fun expected(state: Int, at: CoordGrid): Int =
            when {
                at == SURFACE && state == PerilousMoons.CAM_TORUM -> PerilousMoons.CAM_TORUM_2
                at == RUINS && state == PerilousMoons.TO_NEYPOTZLI -> PerilousMoons.MURALS
                else -> state
            }
    }
}
