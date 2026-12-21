package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.dragonslayer.DragonSlayer
import org.rsmod.content.quests.dragonslayer.DragonSlayer.Companion.DRAGON_SLAYER
import org.rsmod.map.CoordGrid

/**
 * rsmod-backlog#1379: Melzar's Maze's Exit door (`funexit`, 2938,3252, on the west edge of its tile) is the way OUT. The
 * chest room's ladder (`ladder_from_cellar` 2939,9657, Climb-up) comes up in the north-east room (`ladder_cellar`
 * 2939,3257 above it), and the Exit door lets the player from there into the first hall behind Melzar's door. The door
 * had no handler, so the generic door opened it both ways: from the hall, which needs no key, the strict walker went
 * through it, down the ladder and straight into the chest room, past every colour door (run 50697418383, probe run
 * 50698487557: the ladder's foot 2939,9656 reaches the chest's tile with no door between).
 *
 * Every walk and click is on the real map with every live script, as the live server plays them.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class MelzarMazeExitTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - the exit door is locked from the hall`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(DRAGON_SLAYER, DragonSlayer::class) {
                standAt(HALL, teleport = true)
                locOp("funexit", "Open", near = EXIT_DOOR, radius = 0)
                expectMessage("This door is locked.")
                idle(3)
                expectNear(HALL, radius = 0)
            }
        )
    }

    @Test
    fun GameTestState.`strict - the chest room is not reached from the hall`() {
        PlaythroughMode.strict = true
        val refused =
            assertThrows<Throwable> {
                runPlaythrough(
                    playthrough(DRAGON_SLAYER, DragonSlayer::class) {
                        standAt(HALL, teleport = true)
                        standAt(CHEST_SIDE)
                    }
                )
            }
        println("MELZAR-EXIT hall -> chest refused: ${refused.message?.take(400)}")
    }

    @Test
    fun GameTestState.`strict - the way out from the chest room is the ladder and the exit door`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(DRAGON_SLAYER, DragonSlayer::class) {
                standAt(CHEST_SIDE, teleport = true)
                standAt(HALL)
                expectNear(HALL, radius = 0)
            }
        )
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    /**
     * The basement's three Exit doors (cache map: funexit at 2924,9654, 2927,9649 and 2931,9640, also on level 0) open
     * both ways: from the door's own tile the player goes through, and from there back onto it. Worker 3's review of
     * 4a1e67621: a level-0 test made them one-way too.
     */
    @Test
    fun GameTestState.`strict - the basement exit doors open from both sides`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(DRAGON_SLAYER, DragonSlayer::class) {
                for (door in BASEMENT_EXITS) {
                    standAt(door, teleport = true)
                    locOp("funexit", "Open", near = door, radius = 0)
                    idle(3)
                    server("through the exit door at $door") { player ->
                        check(player.coords != door) { "still on the exit door's tile $door" }
                    }
                    locOp("funexit", "Open", near = door, radius = 0)
                    idle(3)
                    expectNear(door, radius = 0)
                }
            }
        )
    }

    private companion object {
        /** The basement's Exit doors (cache map). */
        val BASEMENT_EXITS = listOf(CoordGrid(2924, 9654, 0), CoordGrid(2927, 9649, 0), CoordGrid(2931, 9640, 0))
        /** The Exit door: a straight wall on the west edge of 2938,3252 (angle 0). */
        val EXIT_DOOR = CoordGrid(2938, 3252, 0)
        /** The first hall's side of the Exit door, reached from Melzar's door without a key. */
        val HALL = CoordGrid(2937, 3252, 0)
        /** The chest room: the chest's approach tile (funchestshut 2935,9657 is approached from the south). */
        val CHEST_SIDE = CoordGrid(2935, 9656, 0)
    }
}
