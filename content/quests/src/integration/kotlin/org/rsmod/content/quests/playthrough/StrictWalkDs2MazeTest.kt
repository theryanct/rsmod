package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.Ds2Maze
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.MAZE_CAVE
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.MAZE_SCRIPTS
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.requirements
import org.rsmod.map.CoordGrid

/**
 * The Karamjan Temple walked, in strict mode, from the entrance to the centre plinth: every leg between two agility
 * traps is the walker's own route on the real map, and each trap is climbed from the tile beside it. The legs come from
 * the cache's collision (the maze's open parts joined by its 56 agility traps, the fewest climbs: 11); the Wiki's maze
 * map is an image only. Walking over an armed spike trap hits, so hitpoints are restored after each leg (the spike
 * odds and damage are authored and not under test here); the climbs are past the trap odds (none fail by 90).
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class StrictWalkDs2MazeTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - the karamjan temple walked to the centre plinth`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *MAZE_SCRIPTS) {
                requirements()
                setVarbit("ds2", DragonSlayerII.KEYS)
                setLevel("agility", 99)
                setLevel("hitpoints", 99)

                standAt(MAZE_CAVE, teleport = true)
                locOp("ds2_maze_entrance", "Enter", near = MAZE_CAVE)
                expectNear(Ds2Maze.INSIDE, radius = 2, walkable = true)
                for ((stand, trap, land) in ROUTE) {
                    standAt(stand)
                    val kind = if (trap.x == stand.x) "ds2_agility_trap_ns" else "ds2_agility_trap_ew"
                    locOp(kind, "Climb-over", near = trap, radius = 1, from = stand)
                    expectMessage("You climb over the trap.")
                    expectNear(land, radius = 0)
                    setLevel("hitpoints", 99)
                }
                standAt(Ds2Maze.BY_CENTRE)
                locOp("ds2_maze_plinth_middle", "Take-from", near = Ds2Maze.CENTRE_PLINTH)
                expectCarrying("dragonkin_key_karam")
                expectVarbit("ds2_karam", Ds2Maze.PIECE)
            }
        )
    }

    private companion object {
        private fun c(x: Int, z: Int) = CoordGrid(x, z, 0)

        /** Each leg: the tile walked to, the trap climbed, the tile landed on (Ds2MazeHooks.climbTrap). */
        val ROUTE =
            listOf(
                Triple(c(2835, 9272), c(2835, 9273), c(2835, 9274)),
                Triple(c(2828, 9263), c(2829, 9263), c(2830, 9263)),
                Triple(c(2832, 9255), c(2833, 9255), c(2834, 9255)),
                Triple(c(2842, 9235), c(2843, 9235), c(2844, 9235)),
                Triple(c(2856, 9227), c(2857, 9227), c(2858, 9227)),
                Triple(c(2867, 9222), c(2867, 9221), c(2867, 9220)),
                Triple(c(2871, 9231), c(2871, 9232), c(2871, 9233)),
                Triple(c(2872, 9239), c(2873, 9239), c(2874, 9239)),
                Triple(c(2869, 9251), c(2868, 9251), c(2867, 9251)),
                Triple(c(2864, 9267), c(2865, 9267), c(2866, 9267)),
                Triple(c(2855, 9262), c(2855, 9261), c(2855, 9260)),
            )
    }
}
