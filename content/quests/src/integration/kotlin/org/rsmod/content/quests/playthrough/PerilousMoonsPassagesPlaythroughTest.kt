package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.locs.transports.TransportPassages
import org.rsmod.content.quests.perilousmoon.PerilousMoons
import org.rsmod.content.quests.perilousmoon.PerilousMoons.Companion.PERILOUS_MOONS
import org.rsmod.map.CoordGrid

/**
 * Perilous Moons' two stage moves on the Neypotzli passages (PmPassages, through generic-locs' TransportPassages),
 * strict, on the real map: through the surface passage 5 -> 6, through Cam Torum's north passage 7 -> 8, and nothing
 * else; and the Transcript's doors. Every Neypotzli passage ([NeypotzliPassagesTest.PASSAGES], one list) at stage 0,
 * around each move and each door's stages and with the quest done either lands where its row says or, for a way in
 * below its stage ([refused]), plays its lines and leaves the player where they stood; every way out lands at every
 * stage. A door closed part-way keeps the player out, over a relog too; building supplies open the corner passages at
 * 10; quest gates off open every door. A player below 7 who logs in inside the ruins (the Moons' safe_logout,
 * 1441,9637,1) walks out to the surface through both passages. A relog keeps each moved stage.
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
                        val shut = refused(state, p.at)
                        locOp(p.loc, NeypotzliPassagesTest.OP, near = p.at, radius = 0, expectDialogue = shut)
                        expectNear(if (shut) p.stand else p.land, radius = if (shut) REFUSED_RADIUS else 0, walkable = true)
                        expectState(if (shut) state else expected(state, p.at))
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
    fun GameTestState.`strict - a door closed part-way keeps the player out, supplies or quest gates off let them by`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class) {
                // Attala's three lines at the surface, closed after the first: still outside, and after a relog.
                forceState(0)
                standAt(SURFACE_STAND, teleport = true)
                locOp(BOX, NeypotzliPassagesTest.OP, near = SURFACE, radius = 0, expectDialogue = true, closeAt = CloseAt.AfterPages(1))
                expectNear(SURFACE_STAND, radius = 0, walkable = true)
                relogHere()
                expectNear(SURFACE_STAND, radius = 0, walkable = true)
                expectState(0)
                // A Moon's door at 12, closed on its only line: still in the cavern.
                forceState(PerilousMoons.CAMPS_BUILT)
                standAt(BLOOD_STAND, teleport = true)
                locOp(BOX, NeypotzliPassagesTest.OP, near = BLOOD, radius = 0, expectDialogue = true, closeAt = CloseAt.AfterPages(0))
                expectNear(BLOOD_STAND, radius = REFUSED_RADIUS, walkable = true)
                // At 10 a corner passage refuses without building supplies and lets a player with one through.
                forceState(PerilousMoons.CAMPS)
                standAt(CORNER_STAND, teleport = true)
                locOp(DIAGONAL, NeypotzliPassagesTest.OP, near = CORNER, radius = 0, expectDialogue = true)
                expectNear(CORNER_STAND, radius = REFUSED_RADIUS, walkable = true)
                standAt(CRATE.translate(0, -1), teleport = true)
                locOp(CRATE_LOC, "Take-from", near = CRATE, radius = 0, expectDialogue = true)
                standAt(CORNER_STAND, teleport = true)
                locOp(DIAGONAL, NeypotzliPassagesTest.OP, near = CORNER, radius = 0)
                expectNear(CORNER_LAND, radius = 0, walkable = true)
                // Quest gates off: every door opens at stage 0, as before the quest.
                server("quest gates off") { it.setFeature(Feature.QuestGates, false) }
                forceState(0)
                standAt(SURFACE_STAND, teleport = true)
                locOp(BOX, NeypotzliPassagesTest.OP, near = SURFACE, radius = 0)
                expectNear(GATE_LANDING, radius = 0, walkable = true)
                expectState(0)
                server("quest gates on again") { it.setFeature(Feature.QuestGates, true) }
            }
        )
    }

    /**
     * What makes [REFUSED_RADIUS] the side a refused player came from: every passage's landing is on another level or
     * well away from its stand, so a player within [REFUSED_RADIUS] of the stand has not been let through.
     */
    @Test
    fun `no passage lands within reach of its own stand`() {
        val near =
            NeypotzliPassagesTest.PASSAGES.filter { p ->
                p.land.level == p.stand.level && p.land.chebyshevDistance(p.stand) <= REFUSED_RADIUS + 1
            }
        assertTrue(near.isEmpty(), "landings within ${REFUSED_RADIUS + 1} of their stand: $near")
        assertTrue(NeypotzliPassagesTest.PASSAGES.isNotEmpty())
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
        /**
         * A refused passage moves no one: the player stays on the tile the click walked them to, one step from a
         * stand two tiles off the loc (the diagonal corners, the blood door at 1388,9589); every landing is a
         * teleport far from its stand, so within 1 of the stand is the near side.
         */
        const val REFUSED_RADIUS = 1

        val SURFACE = CoordGrid(1435, 3129, 0)
        val SURFACE_STAND = CoordGrid(1435, 3128, 0)
        val GATE_LANDING = CoordGrid(1439, 9509, 1)
        val GATE_BACK = CoordGrid(1439, 9507, 1)
        val RUINS = CoordGrid(1439, 9600, 1)
        val RUINS_STAND = CoordGrid(1439, 9599, 1)
        val RUINS_LANDING = CoordGrid(1440, 9615, 1)
        val RUINS_BACK = CoordGrid(1439, 9612, 1)
        val SAFE_LOGOUT = CoordGrid(1441, 9637, 1)
        const val DIAGONAL = "pmoon_telebox_diagonal"
        /** The building-supplies crate by Jessamine (PmBuild's tile). */
        const val CRATE_LOC = "pmoon_camp_supplies_3"
        val CRATE = CoordGrid(1436, 9637, 1)
        val CORNER = CoordGrid(1421, 9613, 1)
        val CORNER_STAND = CoordGrid(1423, 9615, 1)
        val CORNER_LAND = CoordGrid(1388, 9575, 0)
        val BLOOD = CoordGrid(1388, 9589, 0)
        val BLOOD_STAND = CoordGrid(1387, 9591, 0)

        /** Stage 0, just below each move, at each, after both, at each door's own stages, and the quest done. */
        val STATES =
            listOf(
                0,
                PerilousMoons.NAGUA_DEAD,
                PerilousMoons.CAM_TORUM,
                PerilousMoons.CAM_TORUM_2,
                PerilousMoons.TO_NEYPOTZLI,
                PerilousMoons.MURALS,
                PerilousMoons.CAMPS,
                PerilousMoons.CAMPS_BUILT,
                PerilousMoons.RITUAL_DONE,
                PerilousMoons.TO_MOONS,
                PerilousMoons.MOONS_DONE,
                PerilousMoons.COMPLETE,
            )

        /** The ruins' corner passages and the caverns' passages to the Moons' antechambers (the Transcript's doors). */
        val CORNERS = listOf(CoordGrid(1421, 9613, 1), CoordGrid(1421, 9650, 1), CoordGrid(1458, 9650, 1))
        val BOSS = listOf(CoordGrid(1388, 9589, 0), CoordGrid(1388, 9591, 0), CoordGrid(1404, 9703, 0), CoordGrid(1509, 9673, 0))

        /**
         * Whether the passage at [at] refuses a player at [state] with quest gates on and no building supplies held:
         * only the ways in, each below its stage; the Moons' doors again from 30 until the quest is done.
         */
        fun refused(state: Int, at: CoordGrid): Boolean =
            state != PerilousMoons.COMPLETE &&
                when (at) {
                    SURFACE -> state < PerilousMoons.CAM_TORUM
                    RUINS -> state < PerilousMoons.TO_NEYPOTZLI
                    in CORNERS -> state < PerilousMoons.CAMPS_BUILT
                    in BOSS -> state < PerilousMoons.TO_MOONS || state >= PerilousMoons.MOONS_DONE
                    else -> false
                }

        fun expected(state: Int, at: CoordGrid): Int =
            when {
                at == SURFACE && state == PerilousMoons.CAM_TORUM -> PerilousMoons.CAM_TORUM_2
                at == RUINS && state == PerilousMoons.TO_NEYPOTZLI -> PerilousMoons.MURALS
                else -> state
            }
    }
}
