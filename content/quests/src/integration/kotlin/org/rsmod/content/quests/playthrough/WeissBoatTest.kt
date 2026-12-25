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
     * sets. (Without the stand-in the strict test still finds the multiloc at Rellekka by its form, and fails on its
     * op check: it has no 'Weiss' op.)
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

    /**
     * The way on from the boat at 68 Agility (the Wiki's object pages: each rockslide, the rope and the ledge need 68
     * going up) and 1 Mining: the cliff path (rockslides, the rope, the ledge, a rockslide, the fallen tree), the town's
     * broken fence and the throne room's stairs down to the Salt Mine. From there the mine's cave (its Enter form placed by
     * bosses specs/duke_sucellus.toml stand_ins) leads on to Duke Sucellus: DukeSucellusRouteTest walks that part.
     */
    @Test
    fun GameTestState.`strict - from rellekka by larry's boat up the cliff into weiss's salt mine at 68 agility`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(COLD_WAR, ColdWar::class) {
                setLevel("agility", AGILITY_UP)
                setLevel("mining", 1)
                standAt(RELLEKKA_SIDE, teleport = true)
                locOp(BOAT_WEISS, "Weiss", near = RELLEKKA_BOAT, radius = 0, from = RELLEKKA_SIDE)
                expectNear(WEISS_LAND, radius = 0, walkable = true)
                standInsAt(ROPE_AT)
                for ((loc, op, at, land) in CLIFF_UP) {
                    locOp(loc, op, near = at, radius = 0)
                    expectNear(land, radius = 0, walkable = true)
                }
                locOp(FENCE, "Cross", near = FENCE_AT, radius = 0, from = FENCE_OUT)
                expectNear(FENCE_IN, radius = 0, walkable = true)
                locOp(THRONE_STAIRS, "Descend", near = THRONE_STAIRS_AT, radius = 2)
                expectNear(MINE_STEPS_LAND, radius = 0, walkable = true)
            }
        )
        assertAllScripts()
    }

    /**
     * The same way back from the Salt Mine to Rellekka at level 1 Agility (downward no obstacle asks for a level):
     * nobody who came this way is stuck at Weiss.
     */
    @Test
    fun GameTestState.`strict - from weiss's salt mine down the cliff and by larry's boat to rellekka at level 1`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(COLD_WAR, ColdWar::class) {
                setLevel("agility", 1)
                setLevel("mining", 1)
                standAt(MINE_STEPS_LAND, teleport = true)
                locOp(MINE_STEPS, "Climb", near = MINE_STEPS_LAND, radius = 2)
                expectNear(THRONE_LAND, radius = 0, walkable = true)
                locOp(FENCE, "Cross", near = FENCE_AT, radius = 0, from = FENCE_IN)
                expectNear(FENCE_OUT, radius = 0, walkable = true)
                standInsAt(ROPE_AT)
                for ((loc, op, at, land) in CLIFF_DOWN) {
                    locOp(loc, op, near = at, radius = 0)
                    expectNear(land, radius = 0, walkable = true)
                }
                locOp(WEISS_BOAT, "Travel", near = WEISS_BOAT_AT, radius = 0)
                expectNear(RELLEKKA_LAND, radius = 0, walkable = true)
            }
        )
        assertAllScripts()
    }

    /** At 67 Agility the first rockslide up is refused with the level line, and the player stays. */
    @Test
    fun GameTestState.`strict - at 67 agility the first rockslide up is refused`() = refusedUp(0)

    /** At 67 Agility the second rockslide up is refused. */
    @Test
    fun GameTestState.`strict - at 67 agility the second rockslide up is refused`() = refusedUp(1)

    /** At 67 Agility the rope up is refused. */
    @Test
    fun GameTestState.`strict - at 67 agility the rope up is refused`() = refusedUp(2)

    /** At 67 Agility the ledge is refused going up. */
    @Test
    fun GameTestState.`strict - at 67 agility the ledge up is refused`() = refusedUp(3)

    /** At 67 Agility the last rockslide up is refused. */
    @Test
    fun GameTestState.`strict - at 67 agility the last rockslide up is refused`() = refusedUp(4)

    /**
     * One upward obstacle at one below its level, each in its own playthrough (messages aren't cleared between steps,
     * so a second check would pass on the first's line): TransportFallback's level line, and the player doesn't move.
     */
    private fun GameTestState.refusedUp(index: Int) {
        PlaythroughMode.strict = true
        val (loc, op, at, _) = CLIFF_UP[index]
        val from = UP_ORIGINS[index]
        runPlaythrough(
            playthrough(COLD_WAR, ColdWar::class) {
                setLevel("agility", AGILITY_UP - 1)
                standInsAt(ROPE_AT)
                standAt(from, teleport = true)
                locOp(loc, op, near = at, radius = 0, from = from)
                expectMessage(TOO_LOW)
                expectNear(from, radius = 0)
            }
        )
        assertAllScripts()
    }

    /**
     * Must-fail for the rope's stand-ins: on the multilocs themselves the rope shows no Climb at my2arm_status 0, so
     * without quest_stand_ins.tsv the cliff path stops at the top of the first rockslides.
     */
    @Test
    fun GameTestState.`without the stand-ins the cliff's rope shows no climb at my arm 0`() =
        runInjectedGameTest(PlaythroughDeps::class) { deps ->
            for ((multi, form) in ROPE_FORMS) {
                val tile = CoordGrid(0, 50, 50, 10, 10)
                allocZoneCollision(tile)
                val loc = placeMapLoc(tile, findLocTypes { it.internalName == multi }.first())
                val row = findLocTypes { it.internalName == form }.first().id
                assertNull(shownEdgeSlot(locTypes, deps.locInteractions, player, loc, row) { it == "Climb" }, "$multi shows Climb at $STATUS 0")
            }
        }

    /**
     * The test world copies the real map zone by zone as the player comes near, and quest_stand_ins.tsv is placed at
     * startup and on each login, where its loc is (live: the whole map at startup). So the zones around [at] are copied
     * and the player logs in again, as the live server has them from the start.
     */
    private fun PlaythroughBuilder.standInsAt(at: CoordGrid) {
        preloadZone(at, radius = 2)
        relog()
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

        // Weiss's cliff path and town (loc_transports_hand.tsv, quest_stand_ins.tsv and the cache map).
        /** The Wiki's level going up the rockslides, the rope and the ledge (none going down). */
        const val AGILITY_UP = 68
        /** The game's line for a row's level (TransportRules.skillRefusal). */
        const val TOO_LOW = "You need an Agility level of 68 to do that."
        /** The upward rows' origins (loc_transports.tsv 33184, 33185, 33190, 33191; the hand file's 33188), CLIFF_UP's order. */
        val UP_ORIGINS =
            listOf(CoordGrid(2852, 3966, 0), CoordGrid(2852, 3964, 0), CoordGrid(2855, 3964, 0), CoordGrid(2853, 3961, 0), CoordGrid(2859, 3962, 0))
        /** The rope's two stand-ins (quest_stand_ins.tsv: 2853,3962 and 2854,3962). */
        val ROPE_AT = CoordGrid(2853, 3962, 0)
        val ROPE_FORMS =
            listOf(
                "my2arm_cliff_shortcut_3" to "my2arm_cliff_shortcut_3_rope",
                "my2arm_cliff_shortcut_3_ropetrail_multi" to "my2arm_cliff_shortcut_3_ropetrail",
            )
        const val FENCE = "my2arm_town_fence_broken"
        val FENCE_AT = CoordGrid(2890, 3948, 0)
        val FENCE_OUT = CoordGrid(2890, 3949, 0)
        val FENCE_IN = CoordGrid(2890, 3948, 0)
        const val THRONE_STAIRS = "my2arm_throneroom_stairsdown"
        val THRONE_STAIRS_AT = CoordGrid(2867, 3939, 0)
        val THRONE_LAND = CoordGrid(2869, 3941, 0)
        const val MINE_STEPS = "my2arm_mine_steps"
        val MINE_STEPS_LAND = CoordGrid(2845, 10351, 0)

        /** One obstacle of the cliff path: the loc, its option, where it stands, where its row lands. */
        data class Hop(val loc: String, val op: String, val at: CoordGrid, val land: CoordGrid)

        val CLIFF_UP =
            listOf(
                Hop("my2arm_cliff_shortcut_1", "Climb", CoordGrid(2852, 3965, 0), CoordGrid(2852, 3964, 0)),
                Hop("my2arm_cliff_shortcut_2", "Climb", CoordGrid(2853, 3964, 0), CoordGrid(2855, 3964, 0)),
                Hop("my2arm_cliff_shortcut_3_ropetrail", "Climb", CoordGrid(2854, 3962, 0), CoordGrid(2853, 3961, 0)),
                Hop("my2arm_cliff_shortcut_4", "Cross", CoordGrid(2854, 3961, 0), CoordGrid(2857, 3961, 0)),
                Hop("my2arm_cliff_shortcut_5", "Climb", CoordGrid(2859, 3961, 0), CoordGrid(2859, 3960, 0)),
                Hop("my2arm_cliff_shortcut_6", "Pass", CoordGrid(2857, 3955, 0), CoordGrid(2857, 3954, 0)),
            )
        val CLIFF_DOWN =
            listOf(
                Hop("my2arm_cliff_shortcut_6", "Pass", CoordGrid(2857, 3955, 0), CoordGrid(2857, 3957, 0)),
                Hop("my2arm_cliff_shortcut_5", "Climb", CoordGrid(2859, 3961, 0), CoordGrid(2859, 3962, 0)),
                Hop("my2arm_cliff_shortcut_4", "Cross", CoordGrid(2854, 3961, 0), CoordGrid(2853, 3961, 0)),
                Hop("my2arm_cliff_shortcut_3_rope", "Climb", CoordGrid(2853, 3962, 0), CoordGrid(2855, 3964, 0)),
                // The rockslide is two locs (2853 and 2854): from the east the player climbs the one beside him.
                Hop("my2arm_cliff_shortcut_2", "Climb", CoordGrid(2854, 3964, 0), CoordGrid(2852, 3964, 0)),
                Hop("my2arm_cliff_shortcut_1", "Climb", CoordGrid(2852, 3965, 0), CoordGrid(2852, 3966, 0)),
            )
    }
}
