package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.LITHKREN_STAIRS
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.LITHKREN_TRAPDOOR
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.ROWBOAT
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.SCRIPTS
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.requirements

/**
 * Lithkren on foot, in strict mode: the built rowboat from Fossil Island lands the player on Lithkren's shore
 * ([DragonSlayerII.LITHKREN_LANDING]), the walker's own route goes up the courtyard's stairs, down through the
 * trapdoor, and back to the island's rowboat, which rows the player back to Fossil Island. Only the start is placed.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class StrictWalkLithkrenTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - lithkren's landing to the courtyard and back to the boat`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                requirements()
                setVarbit("ds2", DragonSlayerII.DOORS)
                standAt(DragonSlayerII.FOSSIL_LANDING, teleport = true)
                locOp("fossil_rowboat_lithkren", "Travel", near = ROWBOAT)
                expectMessage("You board the boat and travel to Lithkren.")
                expectNear(DragonSlayerII.LITHKREN_LANDING, radius = 0)
                locOp("ds2_lithkren_surface_staircase_1", "Climb-up", near = LITHKREN_STAIRS)
                expectLevel(1)
                locOp("ds2_lithkren_surface_trapdoor_1", "Climb-down", near = LITHKREN_TRAPDOOR)
                expectLevel(0)
                locOp("lithkren_rowboat", "Travel", near = DragonSlayerII.LITHKREN_LANDING)
                expectMessage("You board the boat and travel to Fossil Island.")
                expectNear(DragonSlayerII.FOSSIL_LANDING, radius = 0)
            }
        )
    }
}
