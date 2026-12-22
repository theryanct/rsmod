package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.hazeelcult.HazeelCult
import org.rsmod.content.quests.hazeelcult.HazeelCult.Companion.HAZEEL_CULT
import org.rsmod.map.CoordGrid

/**
 * Strict play of Hazeel Cult stops at step 18 (B4 strict run 50774040529): from Alomone in the hideout (2608,9672) there
 * is no route to the Carnilleans' kitchen crate. The way is quest-code crossings the walker doesn't know (#1306): the
 * raft back to the sewer, the cave's stairs up, then the mansion's ladder down to the kitchen. Is a player stuck there?
 * No, if those work by clicking at that stage (Hazeel's side, state 6): this walks that way in strict mode and finds the
 * chest key. Every click is real, and strict mode walks between them.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class StrictWalkHazeelCultTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - from alomone back to the kitchen crate on hazeel's side`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(HAZEEL_CULT, HazeelCult::class) {
                forceState(HazeelCult.H_MET_ALOMONE)
                setVarbit("hazeelcult_given_poison", 1)
                standAt(STOPPED_AT, teleport = true)
                locOp("hazeelsewerraft", "Board", near = HIDEOUT, radius = 10)
                expectNear(SEWER_ENTRANCE, radius = 2)
                locOp("hazeelcultstairs", "Climb-up", near = SEWER_ENTRANCE, radius = 12)
                expectNear(CAVE_OUTSIDE, radius = 3)
                locOp("carnillean_ladder_down", "Climb-down", near = HALL, radius = 12)
                expectNear(KITCHEN, radius = 3)
                locOp("carnilleancrate", "Search", near = KITCHEN)
                expectCarrying("carnilleanchestkey")
            }
        )
    }

    private companion object {
        /** Where strict play stood (step 18), beside Alomone. */
        val STOPPED_AT = CoordGrid(2608, 9672, 0)
        /** HazeelCult.kt: the hideout's raft landing, the sewer entrance, outside the cave, the hall, the kitchen. */
        val HIDEOUT = CoordGrid(2606, 9691, 0)
        val SEWER_ENTRANCE = CoordGrid(2569, 9681, 0)
        val CAVE_OUTSIDE = CoordGrid(2585, 3235, 0)
        val HALL = CoordGrid(2570, 3266, 0)
        val KITCHEN = CoordGrid(2544, 9693, 0)
    }
}
