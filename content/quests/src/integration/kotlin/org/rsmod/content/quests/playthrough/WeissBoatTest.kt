package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.coldwar.ColdWar
import org.rsmod.content.quests.coldwar.ColdWar.Companion.COLD_WAR
import org.rsmod.map.CoordGrid

/**
 * Larry's boat between Rellekka and Weiss (generic-locs quest_stand_ins.tsv and loc_transports_hand.tsv; ColdWar.kt's
 * Travel at Weiss). Making Friends with My Arm isn't built (rsmod-backlog#213): the Rellekka boat's Weiss option, which
 * the cache shows only from my2arm_status 35, is placed for everyone. Every click is a real one, on the real map with
 * every live script: Rellekka to Weiss and back, and Cold War's own Travel on the same boat as it was.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class WeissBoatTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    /** From each of the boat's three boarding tiles (Shortest Path's rows) to Weiss, and home. */
    @Test
    fun GameTestState.`strict - larry's boat sails from each boarding tile to weiss and back`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(COLD_WAR, ColdWar::class) {
                for (tile in BOARDING) {
                    standAt(tile, teleport = true)
                    locOp(BOAT_WEISS, "Weiss", near = RELLEKKA_BOAT, radius = 0, from = tile)
                    expectNear(WEISS_LAND, radius = 0, walkable = true)
                    locOp(WEISS_BOAT, "Travel", near = WEISS_BOAT_AT, radius = 0)
                    expectNear(RELLEKKA_LAND, radius = 0, walkable = true)
                }
            }
        )
        assertAllScripts()
    }

    /**
     * Before the bird hide's materials Iceberg is Larry's line and no trip, as Travel was. Its own playthrough: messages
     * aren't cleared between steps, so after Travel's line the check would pass on that one.
     */
    @Test
    fun GameTestState.`strict - before cold war's iceberg stage iceberg gives larry's line`() {
        PlaythroughMode.strict = true
        runPlaythrough(beforeIceberg("Iceberg"))
        assertAllScripts()
    }

    /** Before the bird hide's materials Travel is Larry's line and no trip (its own playthrough, as Iceberg's). */
    @Test
    fun GameTestState.`strict - before cold war's iceberg stage travel gives larry's line`() {
        PlaythroughMode.strict = true
        runPlaythrough(beforeIceberg("Travel"))
        assertAllScripts()
    }

    private fun beforeIceberg(op: String) =
        playthrough(COLD_WAR, ColdWar::class) {
            standAt(RELLEKKA_SIDE, teleport = true)
            locOp(BOAT_WEISS, op, near = RELLEKKA_BOAT, radius = 0, from = RELLEKKA_SIDE)
            expectMessage(NOT_YET)
            expectNear(RELLEKKA_SIDE, radius = 0)
        }

    /**
     * From Cold War's iceberg stage, and with it finished, Travel and Iceberg are Larry's trip to the iceberg and its
     * boat comes back; Weiss's Travel still goes home to Rellekka. Must-fail: before this item the Weiss boat ran Cold
     * War's Travel (to the iceberg), and Iceberg did nothing before Cold War was finished.
     */
    @Test
    fun GameTestState.`strict - from the iceberg stage and after cold war its boats go to the iceberg and weiss's home`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(COLD_WAR, ColdWar::class) {
                for (stage in listOf(ColdWar.ICEBERG, ColdWar.COMPLETE)) {
                    forceState(ColdWar.real(stage))
                    for (op in listOf("Travel", "Iceberg")) {
                        standAt(RELLEKKA_SIDE, teleport = true)
                        locOp(BOAT_WEISS, op, near = RELLEKKA_BOAT, radius = 0, from = RELLEKKA_SIDE)
                        expectNear(ICE_ARRIVAL, radius = 0)
                        locOp("peng_row_boat_clickzone", "Travel", near = ICE_ARRIVAL, radius = 16)
                        expectNear(COLD_WAR_RELLEKKA, radius = 0)
                    }
                    standAt(RELLEKKA_SIDE, teleport = true)
                    locOp(BOAT_WEISS, "Weiss", near = RELLEKKA_BOAT, radius = 0, from = RELLEKKA_SIDE)
                    expectNear(WEISS_LAND, radius = 0, walkable = true)
                    locOp(WEISS_BOAT, "Travel", near = WEISS_BOAT_AT, radius = 0)
                    expectNear(RELLEKKA_LAND, radius = 0, walkable = true)
                }
            }
        )
        assertAllScripts()
    }

    /**
     * Must-fail for the stand-in: on the multiloc itself the Weiss option shows only from my2arm_status 35, which nothing
     * sets. (The strict test clicks peng_boat_3ops by its placed name: without the stand-in there is none at Rellekka.)
     */
    @Test
    fun GameTestState.`without the stand-in the rellekka boat hides its weiss option below my arm 35`() =
        runInjectedGameTest(PlaythroughDeps::class) { deps ->
            val tile = CoordGrid(0, 50, 50, 10, 10)
            allocZoneCollision(tile)
            val loc = placeMapLoc(tile, findLocTypes { it.internalName == BOAT_MULTI }.first())
            val row = findLocTypes { it.internalName == BOAT_WEISS }.first().id
            val status = deps.varBitTypes.types.getValue(PlaythroughNames.varbit(STATUS))
            assertNull(shownEdgeSlot(locTypes, deps.locInteractions, player, loc, row) { it == "Weiss" }, "Weiss shown at $STATUS 0")
            VarPlayerIntMapSetter.set(player, status, STATUS_WEISS - 1)
            assertNull(shownEdgeSlot(locTypes, deps.locInteractions, player, loc, row) { it == "Weiss" }, "Weiss shown at $STATUS ${STATUS_WEISS - 1}")
            VarPlayerIntMapSetter.set(player, status, STATUS_WEISS)
            assertEquals(3, shownEdgeSlot(locTypes, deps.locInteractions, player, loc, row) { it == "Weiss" }, "Weiss at $STATUS $STATUS_WEISS")
        }

    private fun assertAllScripts() {
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    private companion object {
        const val BOAT_MULTI = "peng_boat_rell"
        const val BOAT_WEISS = "peng_boat_3ops"
        const val WEISS_BOAT = "peng_boat_ice"
        const val STATUS = "my2arm_status"
        const val STATUS_WEISS = 35
        /** ColdWar.kt's line before the bird hide's materials (Authored there). */
        const val NOT_YET = "Larry will take you to the iceberg once you have the materials for his bird hide."

        // loc_transports_hand.tsv (Shortest Path's tiles) and the cache map.
        val RELLEKKA_BOAT = CoordGrid(2708, 3732, 0)
        val RELLEKKA_SIDE = CoordGrid(2707, 3735, 0)
        /** The boat's boarding tiles: Shortest Path's Rellekka, Weiss rows (loc_transports_hand.tsv). */
        val BOARDING = listOf(CoordGrid(2707, 3735, 0), CoordGrid(2707, 3736, 0), CoordGrid(2711, 3732, 0))
        val WEISS_LAND = CoordGrid(2849, 3967, 0)
        val WEISS_BOAT_AT = CoordGrid(2843, 3967, 0)
        val RELLEKKA_LAND = CoordGrid(2706, 3735, 0)
        /** ColdWar.kt's ICE_ARRIVAL and RELLEKKA_ARRIVAL. */
        val ICE_ARRIVAL = CoordGrid(2661, 3989, 1)
        val COLD_WAR_RELLEKKA = CoordGrid(2706, 3734, 0)
    }
}
