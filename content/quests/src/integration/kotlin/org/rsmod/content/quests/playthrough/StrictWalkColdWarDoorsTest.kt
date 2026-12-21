package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.coldwar.ColdWar
import org.rsmod.content.quests.coldwar.ColdWar.Companion.COLD_WAR
import org.rsmod.content.quests.coldwar.PenguinAgility
import org.rsmod.map.CoordGrid

/**
 * rsmod-backlog#1306: strict play of Cold War stops at step 198, in the agility course's finish pen (2653,4040,1), with
 * no route to Larry. The walker doesn't know the base's teleporting doors. Is a player stuck there? No, if the doors
 * work by clicking, as the instructor says: "go through the gate in the fence and use the same door you came out of".
 * This walks that way in strict mode: the gate, the cliff door into the base, the base's exit under the avalanche,
 * then Larry. Every click is real, and strict mode walks between them.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class StrictWalkColdWarDoorsTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - back to larry from the agility course by the base's doors`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(COLD_WAR, ColdWar::class, PenguinAgility::class) {
                setLevel("agility", 30)
                forceState(ColdWar.real(ColdWar.COURSE_DONE))
                standAt(FINISH_PEN, teleport = true)
                locOp("peng_agility_fencing_door", "Open", near = FINISH_PEN, radius = 4)
                locOp("peng_cliffwall_door_mid", "Open", near = AGILITY_OUTSIDE, radius = 8)
                expectNear(AGILITY_INSIDE, radius = 2)
                locOp("peng_base_double_door_mid", "Open", near = BASE_EXIT, radius = 2)
                expectNear(AVALANCHE_OUTSIDE, radius = 2)
                talk("peng_larry_ice", at = LARRY_ICE)
                expectState(ColdWar.real(ColdWar.FIND_ROOM))
            }
        )
    }

    private companion object {
        /** Where strict play stood after the course (#1306 step 198). */
        val FINISH_PEN = CoordGrid(2653, 4040, 1)
        /** ColdWar.kt: where the base's agility door puts you, the cliff door's return, the avalanche exit. */
        val AGILITY_OUTSIDE = CoordGrid(2643, 4033, 1)
        val AGILITY_INSIDE = CoordGrid(2633, 10403, 0)
        val AVALANCHE_OUTSIDE = CoordGrid(2640, 4008, 1)
        /** The base's way out under the avalanche (peng_base_double_door_mid, cache map). */
        val BASE_EXIT = CoordGrid(2658, 10370, 0)
        /** Larry on the iceberg (ColdWarPlaythroughTest LARRY_ICE, 1_41_62_37_22). */
        val LARRY_ICE = CoordGrid(2661, 3990, 1)
    }
}
