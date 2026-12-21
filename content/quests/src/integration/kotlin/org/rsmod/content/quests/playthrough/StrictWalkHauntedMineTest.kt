package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.hauntedmine.HauntedMine
import org.rsmod.content.quests.hauntedmine.HauntedMine.Companion.HAUNTED_MINE
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.map.CoordGrid

/**
 * Strict play of Haunted Mine stops at step 13 (B4 strict run 50774040529): no route from the cart tunnel's arrival
 * (3435,9637) to the glowing fungus (2778,4486); the walker crawled back out and its search hit its 300,000 cap. The
 * mine's ladders are quest code (HauntedMine LADDERS: down by a fixed offset, landing east of the ladder below), which
 * the walker doesn't know (#1306). Is a player stuck there? No, if the ladders join up: from the tunnel's arrival this
 * climbs down level by level (real-map ladders, rev 243), in strict mode, and picks the fungus.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class StrictWalkHauntedMineTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - from the cart tunnel down the ladders to the glowing fungus`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(HAUNTED_MINE, HauntedMine::class) {
                completeOtherQuest(PRIEST_IN_PERIL)
                forceState(HauntedMine.INSIDE)
                standAt(STRICT_STOP, teleport = true)
                locOp("hauntedmine_laddertop", "Climb-down", near = TUNNEL_LADDER, radius = 1)
                expectNear(TUNNEL_LADDER_FOOT, radius = 1)
                locOp("hauntedmine_laddertop_1sw", "Climb-down", near = LADDER_1SW, radius = 1)
                expectNear(LADDER_1SW_FOOT, radius = 1)
                locOp("hauntedmine_laddertop_1e", "Climb-down", near = LADDER_1E, radius = 1)
                expectNear(LADDER_1E_FOOT, radius = 1)
                locOp("glowing_mushroom", "Pick", near = FUNGUS, radius = 1)
                expectCarrying("glowing_fungus")
            }
        )
    }

    private companion object {
        /** B4 strict run 50774040529, HauntedMine step 13: "no route from 0_53_150_43_37" (HauntedMine SECONDARY_INSIDE). */
        val STRICT_STOP = CoordGrid(3435, 9637, 0)
        /** Real-map ladders (rev 243) and their feet: the ladder below + LADDERS' offset, a tile east (climbLadder). */
        val TUNNEL_LADDER = CoordGrid(3422, 9625, 0)
        val TUNNEL_LADDER_FOOT = CoordGrid(2783, 4569, 0)
        val LADDER_1SW = CoordGrid(2798, 4567, 0)
        val LADDER_1SW_FOOT = CoordGrid(2735, 4503, 0)
        val LADDER_1E = CoordGrid(2725, 4486, 0)
        val LADDER_1E_FOOT = CoordGrid(2790, 4486, 0)
        /** A fungus spawn by level 4's ladder (Wiki: "the ladder by the glowing fungus spawn"); 2778,4486 is walled off from it. */
        val FUNGUS = CoordGrid(2793, 4494, 0)
    }
}
