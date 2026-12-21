package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.templeofikov.IkovDungeon
import org.rsmod.content.quests.templeofikov.TempleOfIkov
import org.rsmod.content.quests.templeofikov.TempleOfIkov.Companion.TEMPLE_OF_IKOV
import org.rsmod.map.CoordGrid

/**
 * Strict play of Temple of Ikov stops at step 11 (B4 strict run 50774040529): no route from the Flying Horse Inn to the
 * Chamber of Fear's door. The walker took a ladder near Ardougne ("This doesn't seem to lead anywhere") and its search hit
 * its 300,000 cap. The dungeon's way in is the trapdoor south of Hemenster, in quest code (IkovDungeon surface_trapdoor),
 * which the walker doesn't know (#1306). Is a player stuck there? No, if the trapdoor works at that stage: from Lucien's
 * pub this walks to the trapdoor, in strict mode, goes down, and opens the door with the pendant on.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class StrictWalkTempleOfIkovTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - from lucien's pub by the hemenster trapdoor to the chamber of fear`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(TEMPLE_OF_IKOV, TempleOfIkov::class, IkovDungeon::class) {
                forceState(10)
                give("ikov_pendantoflucien")
                wear("ikov_pendantoflucien")
                standAt(STRICT_STOP, teleport = true)
                locOp("ikov_trapdoor_down", "Open", near = TRAPDOOR, radius = 2)
                expectNear(LADDER_FOOT, radius = 2)
                locOp("ikov_dooroffearl", "Open", near = FEAR_GATE)
                expectNear(FEAR_GATE, radius = 2)
            }
        )
    }

    private companion object {
        /** B4 strict run 50774040529, TempleOfIkov step 11: "no route from 0_40_51_13_57" (the Flying Horse Inn). */
        val STRICT_STOP = coords("0_40_51_13_57")
        /** The surface trapdoor (real map, 2637,3408) and where it puts the player (IkovDungeon LAVA_LADDER_FOOT). */
        val TRAPDOOR = CoordGrid(2637, 3408, 0)
        val LADDER_FOOT = CoordGrid(2637, 9809, 0)
        /** TempleOfIkovPlaythroughTest FEAR_GATE. */
        val FEAR_GATE = CoordGrid(2662, 9815, 0)
    }
}
