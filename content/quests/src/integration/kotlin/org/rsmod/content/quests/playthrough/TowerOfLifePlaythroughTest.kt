package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.toweroflife.TowerOfLife
import org.rsmod.content.quests.toweroflife.TowerOfLife.Companion.TOWER_OF_LIFE
import org.rsmod.map.CoordGrid

/**
 * Tower of Life, one step per OSRS Wiki Quick guide step, from state 0 to complete through the real
 * ops: Effigy and Bonafido, the builder's outfit ('Black-eye''s quiz, a beer for 'The Guns', the
 * trousers in a plant, 'No fingers' talked to and pickpocketed), Bonafido's test, the tower door,
 * the supply crates, the three machines (pressure machine on floor 1, pipe machine on floor 2, the
 * cage on the top floor) driven through their puzzles with the Wiki solutions, Effigy, the
 * Homunculus' creation, its mind set straight (the Wiki's magic answers), Effigy again and the
 * basement Homunculus. The tower's stairs, ladders and trapdoor are the quest's own loc ops. Every
 * Quest Helper value the quest writes is asserted in order (2, 4, 6, 8, 10, 11, 12, 14, 16, 17, then
 * the end state 18), with a relog after each stage (and after each machine).
 *
 * Rolls: the plant with the trousers (1 in 4) and the crates (1 in 4 find nothing) repeat until the
 * item is carried (`locOpUntil`); the pickpocket's roll is seeded to succeed. A beer is given (an
 * item from outside the quest).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TowerOfLifePlaythroughTest {
    /** Set by the scope setup: queues zeros on the test random (a 0.0 roll always succeeds). */
    private var seedRolls: (() -> Unit)? = null

    @Test
    fun GameTestState.`tower of life full playthrough`() =
        runPlaythrough(
            playthrough(TOWER_OF_LIFE, TowerOfLife::class) {
                setLevel("construction", CONSTRUCTION)
                // Not a requirement: keeps the pickpocket on 'No fingers' a near-sure roll too.
                setLevel("thieving", THIEVING)

                // Effigy south of East Ardougne starts it; Bonafido at the tower.
                talk("tol_npc_efergy01", at = EFFIGY, options = listOf("Yes."))
                expectState(STARTED)
                relog()
                talk("tol_npc_barry01", at = BONAFIDO)
                expectState(OUTFIT)
                relog()

                // The outfit. Hat: 'Black-eye''s questions.
                talk("tol_npc_builder01", at = BLACK_EYE, options = listOf("Three", "Torn curtains", "10 clay pieces"))
                expectCarrying(HARD_HAT)
                // Shirt: a beer for 'The Guns'.
                give("beer")
                talk("tol_npc_builder04", at = THE_GUNS)
                expectCarrying(SHIRT)
                expectNotCarrying("beer")
                // Trousers: the plants around the tower (1 in 4 has them).
                locOpUntil("tol_plant4", "Search", near = PLANT, obj = TROUSERS, count = 1, radius = 0, attempts = 60)
                // Boots: talk to 'No fingers', then pickpocket him.
                talk("tol_npc_builder02", at = NO_FINGERS)
                expectVarbit("tol_nofingers_asked", 1)
                seed()
                npcOp("tol_npc_builder02", "Pickpocket", at = NO_FINGERS, expectDialogue = false)
                expectCarrying(BOOTS)
                relog()
                // Wear it all; Bonafido's test.
                for (piece in listOf(HARD_HAT, SHIRT, TROUSERS, BOOTS)) wear(piece)
                talk(
                    "tol_npc_barry01",
                    at = BONAFIDO,
                    options = listOf("Tea", "Whistle for attention", "Your legs are getting a bit cold", "Carry on, it'll fix itself"),
                )
                expectState(BUILDER)
                relog()
                // Into the tower, still in the outfit.
                enterTower(expectDialogue = true)
                expectState(INSIDE)
                relog()

                // Supplies for the pressure and pipe machines (QH's crate per material).
                crate("tol_crate07", BALLS_CRATE, "tol_pressure_ball", 4)
                crate("tol_crate06", SHEETS_CRATE, "tol_metal_sheet", 3)
                crate("tol_crate05", WHEELS_CRATE, "tol_wheel", 4)
                crate("tol_crate02", PIPES_CRATE, "tol_pipe", 4)
                crate("tol_crate04", RIVETS_CRATE, "tol_rivets", 6)
                crate("tol_crate03", RINGS_CRATE, "tol_ring", 5)
                relog()
                // Floor 1: the pressure machine, built and calibrated.
                climbUp(STAIRS_GROUND)
                expectLevel(1)
                locOp("tol_pressure_machine01", "Fix", near = PRESSURE_MACHINE, radius = 0, options = listOf("Yes") + PRESSURE, expectDialogue = true)
                expectVarbit("tol_pres_prog", MACHINE_WORKING)
                expectNotCarrying("tol_pressure_ball")
                relog()
                // Floor 2: the pipe machine.
                climbUp(STAIRS_FIRST)
                expectLevel(2)
                locOp("tol_pipe_machine01", "Fix", near = PIPE_MACHINE, radius = 0, options = listOf("Yes") + PIPES, expectDialogue = true)
                expectVarbit("tol_pipe_prog", MACHINE_WORKING)
                expectNotCarrying("tol_pipe")
                relog()
                // Back down for the cage's bars and binding fluid, then the top floor.
                climbDown(STAIRS_DOWN_SECOND)
                climbDown(STAIRS_DOWN_FIRST)
                expectLevel(0)
                crate("tol_crate10", BARS_CRATE, "tol_bar", 5)
                crate("tol_crate08", GLUE_CRATE, "tol_glue", 4)
                climbToTop()
                locOp("tol_cage_broken", "Fix", near = CAGE, radius = 0, options = listOf("Yes") + CAGE_BARS, expectDialogue = true)
                expectHeard("The tower should be in working order now!")
                expectVarbit("tol_cage_state", 1)
                expectState(INSIDE)
                relog()

                // Tell Effigy; then the top floor: the alchemists make the Homunculus.
                climbDownFromTop()
                exitTower()
                talk("tol_npc_efergy01", at = EFFIGY)
                expectState(TOLD_EFFIGY)
                relog()
                enterTower()
                climbUp(STAIRS_GROUND)
                climbUp(STAIRS_FIRST)
                locOp("area_sanguine_ghetto_ladder_up", "Climb-up", near = LADDER_UP, radius = 0, expectDialogue = true)
                expectLevel(3)
                expectState(CREATED)
                relog()
                // Outside to Effigy: deal with it.
                climbDownFromTop()
                exitTower()
                talk("tol_npc_efergy01", at = EFFIGY)
                expectState(SENT_TO_HOMUNCULUS)
                relog()
                // The Homunculus on the top floor: spoken to (closed at once), then its mind fixed
                // with the Wiki's seven magic answers.
                enterTower()
                climbToTop()
                talk("tol_homonculus_cage_broken", at = HOMUNCULUS_TOP, closeAt = CloseAt.AfterPages(0))
                expectState(HOMUNCULUS_TALKED)
                relog()
                talk("tol_homonculus_cage_broken", at = HOMUNCULUS_TOP, options = MAGIC)
                expectState(MIND_FIXED)
                relog()
                // Effigy: the Homunculus scares the alchemists off.
                climbDownFromTop()
                exitTower()
                talk("tol_npc_efergy01", at = EFFIGY)
                expectState(SCARED)
                expectVarbit("tol_homonc_pres", 1)
                relog()
                // The trapdoor to the basement and the Homunculus there.
                enterTower()
                locOp("tol_trapdoor01", "Open", near = TRAPDOOR, radius = 0)
                expectVarbit("tol_trapdoor_open", 1)
                locOp("tol_trapdoor_open", "Climb-down", near = TRAPDOOR, radius = 0)
                expectNear(BASEMENT, radius = 2)
                talk("tol_homonculus_nocage", at = HOMUNCULUS_BASEMENT)
                expectComplete()
                relog()
                expectComplete()
            }
        ) {
            val scope = this
            seedRolls = { repeat(SEEDED_ROLLS) { scope.random.next = 0 } }
        }

    /** Requirements: Effigy has no work for you below 10 Construction; at 10 he starts it. */
    @Test
    fun GameTestState.`tower of life needs 10 construction`() =
        runPlaythrough(
            playthrough(TOWER_OF_LIFE, TowerOfLife::class) {
                setLevel("construction", CONSTRUCTION - 1)
                talk("tol_npc_efergy01", at = EFFIGY)
                expectHeard("Come back when you've some Construction experience.")
                expectState(0)
                setLevel("construction", CONSTRUCTION)
                talk("tol_npc_efergy01", options = listOf("Yes."))
                expectState(STARTED)
            }
        )

    private fun PlaythroughBuilder.seed() {
        server("seed the pickpocket roll") { seedRolls?.invoke() ?: error("no seeded random") }
    }

    private fun PlaythroughBuilder.crate(crate: String, at: CoordGrid, obj: String, count: Int) {
        locOpUntil(crate, "Search", near = at, obj = obj, count = count, radius = 0, attempts = CRATE_ATTEMPTS)
    }

    /** The tower door from outside (wearing the outfit). */
    private fun PlaythroughBuilder.enterTower(expectDialogue: Boolean = false) {
        locOp("tol_tower_wall_door", "Open", near = DOOR, radius = 0, from = DOOR_OUTSIDE, expectDialogue = expectDialogue)
        expectNear(DOOR_INSIDE, radius = 0)
    }

    private fun PlaythroughBuilder.exitTower() {
        locOp("tol_tower_wall_door", "Open", near = DOOR, radius = 0, from = DOOR_INSIDE)
        expectNear(DOOR_OUTSIDE, radius = 0)
    }

    private fun PlaythroughBuilder.climbUp(stairs: CoordGrid) {
        locOp("tol_stairs01", "Climb-up", near = stairs, radius = 0)
    }

    private fun PlaythroughBuilder.climbDown(stairs: CoordGrid) {
        locOp("tol_gapfill01", "Climb-down", near = stairs, radius = 0)
    }

    private fun PlaythroughBuilder.climbToTop() {
        climbUp(STAIRS_GROUND)
        climbUp(STAIRS_FIRST)
        locOp("area_sanguine_ghetto_ladder_up", "Climb-up", near = LADDER_UP, radius = 0)
        expectLevel(3)
    }

    private fun PlaythroughBuilder.climbDownFromTop() {
        locOp("area_sanguine_ghetto_ladder_down", "Climb-down", near = LADDER_DOWN, radius = 0)
        climbDown(STAIRS_DOWN_SECOND)
        climbDown(STAIRS_DOWN_FIRST)
        expectLevel(0)
    }

    /** Backlog (Ryan): using the beer ON 'The Guns' said "Nothing interesting happens". */
    @Test
    fun GameTestState.`using a beer on the guns gives the shirt`() =
        runPlaythrough(
            playthrough(TOWER_OF_LIFE, TowerOfLife::class) {
                setLevel("construction", CONSTRUCTION)
                talk("tol_npc_efergy01", at = EFFIGY, options = listOf("Yes."))
                talk("tol_npc_barry01", at = BONAFIDO)
                expectState(OUTFIT)
                give("beer")
                useOnNpc("beer", "tol_npc_builder04", at = THE_GUNS)
                expectCarrying(SHIRT)
                expectNotCarrying("beer")
            }
        )

    private companion object {
        /** TowerOfLife's stage consts (private there): the real Quest Helper values. */
        const val STARTED = 2
        const val OUTFIT = 4
        const val BUILDER = 6
        const val INSIDE = 8
        const val TOLD_EFFIGY = 10
        const val CREATED = 11
        const val SENT_TO_HOMUNCULUS = 12
        const val HOMUNCULUS_TALKED = 14
        const val MIND_FIXED = 16
        const val SCARED = 17
        /** TowerOfLife.MACHINE_WORKING (internal there). */
        const val MACHINE_WORKING = 2

        const val CONSTRUCTION = 10
        const val THIEVING = 99
        const val SEEDED_ROLLS = 16
        const val CRATE_ATTEMPTS = 40

        const val HARD_HAT = "tol_player_construction_hardhat"
        const val SHIRT = "tol_player_construction_shirt"
        const val TROUSERS = "tol_player_construction_trousers"
        const val BOOTS = "tol_player_construction_boots"

        /**
         * The pressure machine (TowerOfLife's PRESSURE_SOLUTION, the Wiki's): pipe 1 left x2;
         * left lever, pipe 2 left x2; pipe 3 right 1; right lever, pipe 4 right 2. Each pipe is
         * then turned right three times to fill it.
         */
        val PRESSURE: List<String> =
            buildList {
                fun turn(dir: String, valve: Int, times: Int) =
                    repeat(times) { add("Turn a valve $dir"); add("Valve $valve") }
                turn("left", 1, 2)
                turn("right", 1, 3)
                add("Pull down the left lever")
                turn("left", 2, 2)
                turn("right", 2, 3)
                turn("right", 3, 1)
                turn("right", 3, 3)
                add("Pull down the right lever")
                turn("right", 4, 2)
                turn("right", 4, 3)
            }

        /** The pipe machine: the five pieces, then the end piece turned twice. */
        val PIPES: List<String> = List(5) { "Fit the next pipe piece" } + List(2) { "Turn the end piece" }

        /** The cage: the Quick guide's bars, side by side. */
        val CAGE_BARS: List<String> =
            buildList {
                fun bar(vertical: Boolean, size: Int) {
                    add(if (vertical) "Vertical bar" else "Horizontal bar")
                    add("Size $size")
                }
                bar(false, 2); bar(false, 3); bar(true, 2)
                bar(false, 2); bar(true, 2); bar(true, 4)
                bar(false, 4); bar(true, 2); bar(true, 3)
                bar(false, 2); bar(false, 2); bar(true, 2)
            }

        /** The Quick guide's magic answers (one per question set, in order). */
        val MAGIC =
            listOf(
                "With the aid of 5 fire runes.",
                "With the help of the magical dragonstones!",
                "Runecraft, enchant jewellery, perform alchemy.",
                "Turn them into bananas or peaches!",
                "Depends where you are headed, but teleport spells are a safe bet.",
                "Yes, you can make magic potions to boost your skills.",
                "By harnessing the power of the gods!",
            )

        /** World spawns (the alchemists' and the Homunculus' multinpc bases). */
        val EFFIGY = coords("0_41_50_16_19")
        val BONAFIDO = coords("0_41_50_27_27")
        val BLACK_EYE = coords("0_41_50_22_28")
        val NO_FINGERS = coords("0_41_50_20_23")
        val THE_GUNS = coords("0_41_50_20_26")
        val HOMUNCULUS_TOP = coords("3_41_50_25_19")
        val HOMUNCULUS_BASEMENT = coords("0_47_68_30_28")

        /** Map locs (cache map squares). */
        val PLANT = CoordGrid(2655, 3212, 0)
        val DOOR = CoordGrid(2649, 3225, 0)
        val DOOR_OUTSIDE = CoordGrid(2649, 3225, 0)
        val DOOR_INSIDE = CoordGrid(2649, 3224, 0)
        val STAIRS_GROUND = CoordGrid(2644, 3219, 0)
        val STAIRS_DOWN_FIRST = CoordGrid(2644, 3219, 1)
        val STAIRS_FIRST = CoordGrid(2652, 3219, 1)
        val STAIRS_DOWN_SECOND = CoordGrid(2652, 3219, 2)
        val LADDER_UP = CoordGrid(2647, 3221, 2)
        val LADDER_DOWN = CoordGrid(2647, 3221, 3)
        val PRESSURE_MACHINE = CoordGrid(2648, 3222, 1)
        val PIPE_MACHINE = CoordGrid(2649, 3214, 2)
        val CAGE = CoordGrid(2648, 3217, 3)
        val TRAPDOOR = CoordGrid(2648, 3212, 0)
        val BALLS_CRATE = CoordGrid(2644, 3216, 0)
        val SHEETS_CRATE = CoordGrid(2643, 3219, 0)
        val WHEELS_CRATE = CoordGrid(2655, 3217, 0)
        val PIPES_CRATE = CoordGrid(2648, 3222, 0)
        val RIVETS_CRATE = CoordGrid(2654, 3220, 0)
        val RINGS_CRATE = CoordGrid(2652, 3222, 0)
        val BARS_CRATE = CoordGrid(2650, 3212, 0)
        val GLUE_CRATE = CoordGrid(2651, 3213, 0)

        /** TowerOfLife's BASEMENT arrival. */
        val BASEMENT = CoordGrid(3038, 4376, 0)
    }
}
