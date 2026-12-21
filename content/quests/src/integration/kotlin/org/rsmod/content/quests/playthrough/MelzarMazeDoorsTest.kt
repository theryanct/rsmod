package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.dragonslayer.DragonSlayer
import org.rsmod.content.quests.dragonslayer.DragonSlayer.Companion.DRAGON_SLAYER
import org.rsmod.map.CoordGrid

/**
 * rsmod-backlog#1379, Ryan's find: in Melzar's Maze the keys got used up but the doors never opened. The door script
 * only moved the player one tile (probe run 50702523154: every one of the 14 colour doors, from both sides, moved the
 * player and took the key), so the door stayed shut on screen, every door took a key, the way back too, and a wrong door
 * led on like the right one.
 *
 * OSRS Wiki, Melzar's Maze: "Only one door leads players to the next floor; the rest will send them back to the
 * previous floor." Key (Melzar's Maze): "Once a key is used with a door, it will disappear." Which door is right is
 * Quest Helper's (tools/quest-check/qh_steps.tsv, dragonslayer openRedDoor .. openGreenDoor). Each door's start side
 * is the side its floor's start reaches on the real map with every door shut (probe run 50703396107).
 *
 * Every click is a real one, on the real map with every live script, as the live server plays it.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class MelzarMazeDoorsTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    internal class Door(val loc: String, val key: String, val at: CoordGrid, val start: CoordGrid, val through: CoordGrid)

    @Test
    fun GameTestState.`strict - the red door opens with its key, closes behind, and the way back is free`() = rightDoor(RED)

    @Test
    fun GameTestState.`strict - the orange door opens with its key, closes behind, and the way back is free`() = rightDoor(ORANGE)

    @Test
    fun GameTestState.`strict - the yellow door opens with its key, closes behind, and the way back is free`() = rightDoor(YELLOW)

    @Test
    fun GameTestState.`strict - the blue door opens with its key, closes behind, and the way back is free`() = rightDoor(BLUE)

    @Test
    fun GameTestState.`strict - the magenta door opens with its key, closes behind, and the way back is free`() = rightDoor(MAGENTA)

    @Test
    fun GameTestState.`strict - the green door opens with its key, closes behind, and the way back is free`() = rightDoor(GREEN)

    @Test
    fun GameTestState.`strict - a wrong red door takes the key and sends you out of the maze`() = wrongDoor(WRONG_RED, OUTSIDE)

    @Test
    fun GameTestState.`strict - a wrong orange door takes the key and sends you back to the ground floor`() = wrongDoor(WRONG_ORANGE, RAT_ROOM)

    @Test
    fun GameTestState.`strict - a wrong yellow door takes the key and sends you back to the first floor`() = wrongDoor(WRONG_YELLOW, GHOST_ROOM)

    @Test
    fun GameTestState.`strict - without its key the red door is locked`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(DRAGON_SLAYER, DragonSlayer::class) {
                forceState(DragonSlayer.EXPLAINED)
                standAt(RED.start, teleport = true)
                locOp(RED.loc, "Open", near = RED.at, radius = 0)
                expectMessage("This door is locked.")
                idle(3)
                expectNear(RED.start, radius = 0)
            }
        )
    }

    /**
     * The whole maze as Quest Helper walks it (dragonslayer enterMelzarsMaze .. openMelzarChest, [walkMelzarMaze]):
     * each step is walked to by the strict walker on the real map, each right door takes its key, and the chest gives
     * Melzar's map piece. The dragon slayer playthroughs walk the same route.
     */
    @Test
    fun GameTestState.`strict - the whole maze from the maze door to the chest`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(DRAGON_SLAYER, DragonSlayer::class) {
                forceState(DragonSlayer.EXPLAINED)
                standAt(OUTSIDE, teleport = true)
                give("melzarkey")
                walkMelzarMaze()
                locOp("funchestshut", "Open", near = CHEST, radius = 0, expectDialogue = true)
                expectCarrying("mappart1")
            }
        )
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    private fun GameTestState.rightDoor(door: Door) {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(DRAGON_SLAYER, DragonSlayer::class) {
                forceState(DragonSlayer.EXPLAINED)
                standAt(door.start, teleport = true)
                give(door.key)
                locOp(door.loc, "Open", near = door.at, radius = 0)
                server("the ${door.loc} stands open") { checkNotNull(world).checkOpen(door, open = true) }
                expectNear(door.through, radius = 0)
                expectNotCarrying(door.key)
                expectMessage(KEY_GONE)
                idle(SHUT_AGAIN)
                server("the ${door.loc} is shut again") { checkNotNull(world).checkOpen(door, open = false) }
                // The way back, with no key: the door opens and lets the player through.
                locOp(door.loc, "Open", near = door.at, radius = 0)
                expectNear(door.start, radius = 0)
            }
        ) {
            world = this
        }
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    private fun GameTestState.wrongDoor(door: Door, sentTo: CoordGrid) {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(DRAGON_SLAYER, DragonSlayer::class) {
                forceState(DragonSlayer.EXPLAINED)
                standAt(door.start, teleport = true)
                give(door.key)
                locOp(door.loc, "Open", near = door.at, radius = 0)
                idle(3)
                expectNotCarrying(door.key)
                expectMessage(WRONG_DOOR)
                expectNear(sentTo, radius = 0)
            }
        )
    }

    /** The shut door is gone from its tile and its open twin stands beside it, or the other way round. */
    private fun GameTestScope.checkOpen(door: Door, open: Boolean) {
        val near = (-1..1).flatMap { dx -> (-1..1).map { dz -> door.at.translate(dx, dz) } }
        val names = near.flatMap { tile -> findLocs(tile).filter { it.coords == tile }.map { "${locTypes[it].internalName}@${tile.x},${tile.z}" }.toList() }
        val shut = "${door.loc}@${door.at.x},${door.at.z}" in names
        val opened = names.any { it.startsWith("${door.loc}_open@") }
        check(shut != open && opened == open) { "${door.loc} at ${door.at} should be ${if (open) "open" else "shut"}; locs there: $names" }
    }

    internal companion object {
        const val KEY_GONE = "The key disintegrates as it unlocks the door."
        /** Ours: the Wiki gives no line for a wrong door (DragonSlayer.WRONG_DOOR). */
        const val WRONG_DOOR = "The door leads you back the way you came."
        /** Ticks after the click by which the door has shut again. */
        const val SHUT_AGAIN = 8

        // Start: the side the floor's start reaches with every door shut; through: the other side.
        val RED = Door("reddoor", "redkey", CoordGrid(2926, 3253, 0), CoordGrid(2926, 3253, 0), CoordGrid(2925, 3253, 0))
        val ORANGE = Door("orangedoor", "orangekey", CoordGrid(2931, 3253, 1), CoordGrid(2930, 3253, 1), CoordGrid(2931, 3253, 1))
        val YELLOW = Door("yellowdoor", "yellowkey", CoordGrid(2924, 3249, 2), CoordGrid(2924, 3250, 2), CoordGrid(2924, 3249, 2))
        val BLUE = Door("bluedoor", "bluekey", CoordGrid(2931, 9644, 0), CoordGrid(2931, 9644, 0), CoordGrid(2930, 9644, 0))
        val MAGENTA = Door("magentadoor", "magentakey", CoordGrid(2929, 9652, 0), CoordGrid(2929, 9651, 0), CoordGrid(2929, 9652, 0))
        val GREEN = Door("greendoor", "greenkey", CoordGrid(2936, 9655, 0), CoordGrid(2936, 9655, 0), CoordGrid(2936, 9656, 0))

        val WRONG_RED = Door("reddoor", "redkey", CoordGrid(2926, 3248, 0), CoordGrid(2926, 3248, 0), CoordGrid(2925, 3248, 0))
        val WRONG_ORANGE = Door("orangedoor", "orangekey", CoordGrid(2931, 3250, 1), CoordGrid(2930, 3250, 1), CoordGrid(2931, 3250, 1))
        val WRONG_YELLOW = Door("yellowdoor", "yellowkey", CoordGrid(2931, 3249, 2), CoordGrid(2931, 3250, 2), CoordGrid(2931, 3249, 2))

        /** Outside Melzar's door (melzardoor 2941,3248; its Open row's outside tile). */
        val OUTSIDE = CoordGrid(2941, 3248, 0)
        val MELZAR_DOOR = CoordGrid(2941, 3248, 0)
        /** Melzar's chest (funchestshut; Quest Helper openMelzarChest). */
        val CHEST = CoordGrid(2935, 9657, 0)
        /** The ground floor's start, where the zombie rat is (Quest Helper killRat). */
        val RAT_ROOM = CoordGrid(2933, 3250, 0)
        /** The first floor's start, where the ghost is (Quest Helper killGhost). */
        val GHOST_ROOM = CoordGrid(2927, 3253, 1)
    }
}

/**
 * Melzar's Maze from outside the maze door (maze key in the pack) to the green door's far side, by Quest Helper's route
 * (dragonslayer enterMelzarsMaze .. openGreenDoor): each floor's right door takes its key and the ladders lead on. The
 * fights that drop the colour keys are not played here, so each key is given just before its door. Every step is a real
 * click that the strict walker reaches on the real map.
 */
internal fun PlaythroughBuilder.walkMelzarMaze() {
    val doors = MelzarMazeDoorsTest
    locOp("melzardoor", "Open", near = doors.MELZAR_DOOR, radius = 0)
    for (door in listOf(doors.RED, doors.ORANGE, doors.YELLOW)) {
        give(door.key)
        locOp(door.loc, "Open", near = door.at, radius = 0, from = door.start)
        expectNotCarrying(door.key)
        when (door) {
            doors.RED -> locOp("ladder", "Climb-up", near = CoordGrid(2928, 3256, 0), radius = 0)
            doors.ORANGE -> locOp("ladder", "Climb-up", near = CoordGrid(2934, 3254, 1), radius = 0)
            else -> {
                locOp("laddertop", "Climb-down", near = CoordGrid(2940, 3240, 2), radius = 0)
                locOp("laddertop", "Climb-down", near = CoordGrid(2937, 3240, 1), radius = 0)
                locOp("funladdertop", "Climb-down", near = CoordGrid(2932, 3240, 0), radius = 0)
            }
        }
    }
    for (door in listOf(doors.BLUE, doors.MAGENTA, doors.GREEN)) {
        give(door.key)
        locOp(door.loc, "Open", near = door.at, radius = 0, from = door.start)
        expectNotCarrying(door.key)
    }
}
