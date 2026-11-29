package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.toweroflife.TowerOfLife
import org.rsmod.content.quests.toweroflife.TowerOfLife.Companion.TOWER_OF_LIFE
import org.rsmod.map.CoordGrid

/**
 * Tower of Life played from scratch along the OSRS Wiki Quick guide route. Npc coords are the
 * world spawns (`content/quests/.../npcs.toml` for Effigy and both Homunculus multinpcs,
 * `world-spawns/.../npcs_members_infobox.toml` for the builders and alchemists); the spawned
 * names are the multinpc bases (`tol_npc_efergy01_multi`, `tol_homonculus_multi`,
 * `tol_homonculus_multi2`), not the children the quest binds. Option labels come from
 * `tower_of_life.dialogue` and, for the authored machine / Homunculus stand-ins (chatbox menus in
 * place of the cache interfaces), from the labels in `TowerOfLife.kt`.
 *
 * The Wiki guide has no map pins for the tower's locs (only the trousers plant, 2656,3212), so
 * each loc is searched around the floor it sits on: the tower spans `TowerOfLife.TOWER_X/Z`
 * (2642..2656, 3211..3225), the pressure machine is on floor 1 (north side), the pipe machine on
 * floor 2 (south side), the cage on the top floor (3) beside the caged Homunculus' spawn, the
 * trapdoor by `TRAPDOOR_TOP` (2649,3213). If a loc isn't within the radius the runner places one
 * and logs WARN.
 *
 * Random rolls are seeded through the test scope's VariableGameRandom (only the quest script
 * draws from it), in this order: the plant has the trousers (`randomBoolean(4)`: 0), the
 * pickpocket succeeds (`randomDouble`: 0.0), one crate search doesn't fail (`randomBoolean(4)`:
 * 1) and hands out the first material still needed (`pick`: 0 = a coloured ball). The other 34
 * materials are given, not searched (gathering isn't under test).
 *
 * Door caveat: `TowerOfLife.useDoor` decides "outside" by `player.z < door.z` while the runner's
 * `approach` tries the ring south of a loc first, which is inside the tower (the entrance faces
 * Bonafido to the north). If the door step leaves the state at BUILDER the runner put the player
 * inside before the click; check the step log before blaming the quest.
 *
 * Stage values mirror `TowerOfLife`'s private constants (`TowerOfLife.kt:766-776`).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TowerOfLifePlaythroughTest {
    /**
     * The route up to Bonafido's builder test (state BUILDER). It stops at the tower door: the
     * runner's `approach` tries the tile south-west of a loc first, and south of the entrance is
     * inside the tower (Bonafido's spawn allocates that zone, so the tile counts as walkable).
     * `TowerOfLife.useDoor` then sees `player.z < door.z`, walks the player out and never opens
     * "Entering the Tower of Life". The full route is kept, disabled, below.
     */
    @Test
    fun GameTestState.`tower of life playthrough to the builder test`() =
        runPlaythroughWith(
            playthrough(TOWER_OF_LIFE, TowerOfLife::class) {
                toBuilderTest()
                // NOT DRIVEN from here: entering the tower (see the KDoc above).
            },
            towerOfLifeRolls,
        )

    /**
     * The whole Quick guide route. Everything after the door is traced from the code only (the
     * machine, cage and Homunculus menu sequences); it has never run.
     */
    @Disabled("runner approach lands inside the tower; door entry needs an approach-side hint")
    @Test
    fun GameTestState.`tower of life playthrough`() =
        runPlaythroughWith(
            playthrough(TOWER_OF_LIFE, TowerOfLife::class) {
                toBuilderTest()
                // Enter the tower still wearing the costume (see the door caveat in the class KDoc).
                locOp(
                    "tol_tower_wall_door",
                    "Open",
                    near = DOOR,
                    radius = 6,
                    expectDialogue = true,
                )
                expectState(INSIDE)

                // Supplies: one real crate search (seeded: a coloured ball), the rest given.
                locOp("tol_crate01", "Search", near = TOWER_FLOOR_0, radius = 10)
                expectCarrying("tol_pressure_ball")
                give("tol_pressure_ball", 3)
                give("tol_metal_sheet", 3)
                give("tol_wheel", 4)

                // Pressure machine (floor 1): build it, then the Wiki's valve/lever solution
                // (authored chatbox stand-in for the tol_pressure_machine interface).
                locOp(
                    "tol_pressure_machine01",
                    "Fix",
                    near = PRESSURE_MACHINE,
                    radius = 10,
                    options = listOf("Yes") + PRESSURE_SOLUTION,
                    expectDialogue = true,
                )
                expectNotCarrying("tol_pressure_ball")
                expectVarbit("tol_pres_prog", 2)
                expectState(INSIDE)

                // Pipe machine (floor 2): build it, fit the five pieces, turn the end piece twice.
                give("tol_pipe", 4)
                give("tol_ring", 5)
                give("tol_rivets", 6)
                locOp(
                    "tol_pipe_machine01",
                    "Fix",
                    near = PIPE_MACHINE,
                    radius = 10,
                    options =
                        listOf("Yes") +
                            List(5) { "Fit the next pipe piece" } +
                            List(2) { "Turn the end piece" },
                    expectDialogue = true,
                )
                expectNotCarrying("tol_pipe")
                expectVarbit("tol_pipe_prog", 2)
                expectState(INSIDE)

                // Cage (top floor): build it, then the Wiki's bars for each of the four sides.
                give("tol_bar", 5)
                give("tol_glue", 4)
                locOp(
                    "tol_cage_broken",
                    "Fix",
                    near = CAGE,
                    radius = 8,
                    options = listOf("Yes") + CAGE_SOLUTION,
                    expectDialogue = true,
                )
                expectNotCarrying("tol_bar")
                expectVarbit("tol_cage_state", 1)
                expectState(FIXED)

                // Finishing up 1: tell Effigy.
                talk("tol_npc_efergy01_multi")
                expectState(TOLD_EFFIGY)

                // Finishing up 2: up to the top floor for the cutscene (only climb() sets it).
                locOp(
                    "tol_stairs01",
                    "Climb-up",
                    near = TOWER_FLOOR_2,
                    radius = 10,
                    expectDialogue = true,
                )
                expectState(CREATED)

                // Finishing up 3: outside to Effigy.
                talk("tol_npc_efergy01_multi")
                expectState(SENT_TO_HOMUNCULUS)

                // Finishing up 4: the Homunculus' questions, the Wiki's 'Logic' route.
                talk("tol_homonculus_multi", at = CAGED_HOMUNCULUS, options = LOGIC_ANSWERS)
                expectState(MIND_FIXED)

                // Finishing up 5: Effigy again; the Homunculus scares the alchemists off.
                talk("tol_npc_efergy01_multi")
                expectState(SCARED)
                expectVarbit("tol_homonc_pres", 1)

                // Finishing up 6: the trapdoor south in the tower, down to the dungeon, and the
                // Homunculus to the north.
                locOp("tol_trapdoor01", "Open", near = TRAPDOOR, radius = 6)
                expectVarbit("tol_trapdoor_open", 1)
                locOp("tol_trapdoor_open", "Climb-down", near = TRAPDOOR, radius = 6)
                talk("tol_homonculus_multi2", at = BASEMENT_HOMUNCULUS)
                expectComplete()
            },
            towerOfLifeRolls,
        )

    /** Quick guide "Getting started" up to passing Bonafido's test (state BUILDER). */
    private fun PlaythroughBuilder.toBuilderTest() {
        // Requirement: Construction 10. Without it Effigy turns you away.
        talk("tol_npc_efergy01_multi", at = EFFIGY)
        expectState(0)
        setLevel("construction", 10)

        // Start: Effigy, "Sure, why not." (the "Yes." option).
        talk("tol_npc_efergy01_multi", options = listOf("Yes."))
        expectState(STARTED)

        // Bonafido at the tower's entrance asks for a builder's costume.
        talk("tol_npc_barry01", at = BONAFIDO)
        expectState(OUTFIT)

        // Hat: 'Black-eye''s quiz (Three, Torn curtains, 10 clay pieces).
        talk(
            "tol_npc_builder01",
            at = BLACK_EYE,
            options = listOf("Three", "Torn curtains", "10 clay pieces"),
        )
        expectCarrying("tol_player_construction_hardhat")

        // Shirt: give a beer to 'The Guns'.
        give("beer")
        useOnNpc("beer", "tol_npc_builder04", at = THE_GUNS)
        expectNotCarrying("beer")
        expectCarrying("tol_player_construction_shirt")

        // Trousers: search the plants south-east of the tower (seeded: found).
        locOp("tol_plant4", "Search", near = TROUSERS_PLANT, expectDialogue = true)
        expectCarrying("tol_player_construction_trousers")

        // Boots: talk to 'No fingers', then pickpocket him (seeded: success).
        talk("tol_npc_builder02", at = NO_FINGERS)
        expectVarbit("tol_nofingers_asked", 1)
        npcOp("tol_npc_builder02", "Pickpocket", expectDialogue = false)
        expectCarrying("tol_player_construction_boots")
        expectState(OUTFIT)

        // Wear the full costume and pass Bonafido's test.
        wear("tol_player_construction_hardhat")
        wear("tol_player_construction_shirt")
        wear("tol_player_construction_trousers")
        wear("tol_player_construction_boots")
        talk(
            "tol_npc_barry01",
            options =
                listOf(
                    "Tea",
                    "Whistle for attention",
                    "Your legs are getting a bit cold",
                    "Carry on, it'll fix itself",
                ),
        )
        expectState(BUILDER)
    }

    /* Harness (as UiPlaythroughTest.runPlaythroughWith) */

    private fun GameTestState.runPlaythroughWith(
        playthrough: Playthrough,
        setup: GameTestScope.() -> Unit,
    ) {
        resetQuestTalk()
        val mapLocs = realMapLocs()
        val scripts = playthrough.scripts.toTypedArray()
        runInjectedGameTest(PlaythroughDeps::class, null, *scripts) { deps ->
            setup()
            PlaythroughRunner(this, deps, mapLocs, playthrough).run()
        }
    }

    /** The quest's random draws, in the order the route makes them (see the class KDoc). */
    private val towerOfLifeRolls: GameTestScope.() -> Unit = {
        random.next = 0 // searchPlant: randomBoolean(PLANT_CHANCE) -> the plant has the trousers.
        random.then = 0 // TolClaims pickpocket: statRandom's randomDouble 0.0 -> success.
        random.then = 1 // searchCrate: randomBoolean(CRATE_FAIL_CHANCE) false -> found.
        random.then = 0 // searchCrate: pick(needed) -> the first needed, a coloured ball.
    }

    private companion object {
        /* TowerOfLife.kt:766-776 (private there). */
        const val STARTED = 2
        const val OUTFIT = 3
        const val BUILDER = 4
        const val INSIDE = 6
        const val FIXED = 8
        const val TOLD_EFFIGY = 11
        const val CREATED = 12
        const val SENT_TO_HOMUNCULUS = 14
        const val MIND_FIXED = 16
        const val SCARED = 17

        /** tol_npc_efergy01_multi spawn (quests npcs.toml). */
        val EFFIGY = coords("0_41_50_16_19")
        /** tol_npc_barry01 spawn, at the tower's entrance. */
        val BONAFIDO = coords("0_41_50_27_27")
        /** tol_npc_builder01 spawn. */
        val BLACK_EYE = coords("0_41_50_22_28")
        /** tol_npc_builder04 spawn. */
        val THE_GUNS = coords("0_41_50_20_26")
        /** tol_npc_builder02 spawn. */
        val NO_FINGERS = coords("0_41_50_20_23")
        /** tol_homonculus_multi spawn, top floor by the cage. */
        val CAGED_HOMUNCULUS = coords("3_41_50_25_19")
        /** tol_homonculus_multi2 spawn, basement north of the ladder. */
        val BASEMENT_HOMUNCULUS = coords("0_47_68_30_28")

        /** Wiki map pin for the trousers plant. */
        val TROUSERS_PLANT = CoordGrid(2656, 3212, 0)
        /** The north wall, between Bonafido and the tower. */
        val DOOR = CoordGrid(2650, 3225, 0)
        val TOWER_FLOOR_0 = CoordGrid(2649, 3218, 0)
        val TOWER_FLOOR_2 = CoordGrid(2649, 3218, 2)
        /** Floor 1, north side. */
        val PRESSURE_MACHINE = CoordGrid(2649, 3222, 1)
        /** Floor 2, south side. */
        val PIPE_MACHINE = CoordGrid(2649, 3214, 2)
        /** Top floor, by the caged Homunculus. */
        val CAGE = CoordGrid(2649, 3219, 3)
        /** TowerOfLife.TRAPDOOR_TOP (where the basement ladder lands). */
        val TRAPDOOR = CoordGrid(2649, 3213, 0)

        private fun valve(dir: String, valve: Int, times: Int): List<String> =
            List(times) { listOf("Turn a valve $dir", "Valve $valve") }.flatten()

        /**
         * The Wiki's pressure machine solution, then "turn it right until the pipe is filled"
         * (FULL = 3 turns once a pipe's leak is blocked). The stand-in blocks a leak as soon as
         * the valve reaches the target position, so Wiki turns past it fill/drain the pipe.
         */
        val PRESSURE_SOLUTION: List<String> =
            // Pipe 2: left lever down, valve 2 left twice, then fill.
            listOf("Pull down the left lever") +
                valve("left", 2, 2) +
                valve("right", 2, 3) +
                // Pipe 4: right lever down, valve 4 right three times and left once, then fill.
                listOf("Pull down the right lever") +
                valve("right", 4, 3) +
                valve("left", 4, 1) +
                valve("right", 4, 3) +
                // Pipe 3: right lever back up, valve 3 right twice and left once, then fill.
                listOf("Lift the right lever") +
                valve("right", 3, 2) +
                valve("left", 3, 1) +
                valve("right", 3, 3) +
                // Pipe 1: left lever back up, valve 1 left twice, then fill.
                listOf("Lift the left lever") +
                valve("left", 1, 2) +
                valve("right", 1, 3)

        private fun bar(orientation: String, size: Int): List<String> =
            listOf("$orientation bar", "Size $size")

        /** The Wiki's cage bars, side by side (orientation menu, then size menu, per bar). */
        val CAGE_SOLUTION: List<String> =
            bar("Horizontal", 2) + bar("Horizontal", 3) + bar("Vertical", 2) +
                bar("Horizontal", 2) + bar("Vertical", 2) + bar("Vertical", 4) +
                bar("Horizontal", 4) + bar("Vertical", 2) + bar("Vertical", 3) +
                bar("Horizontal", 2) + bar("Horizontal", 2) + bar("Vertical", 2)

        /** Wiki 'Logic' route: 1, 3, 3, 1, 2, 2, 3 over the first seven question sets. */
        val LOGIC_ANSWERS =
            listOf(
                "Get some logs and a tinderbox.",
                "By ignition of gas in their belly as they exhale.",
                "Fletching, Crafting, Smithing.",
                "Bury them.",
                "Run, run as fast as you can.",
                "People mix together ingredients in vials. The nutrients will help you.",
                "Take some essence to an altar and use a talisman.",
            )
    }
}
