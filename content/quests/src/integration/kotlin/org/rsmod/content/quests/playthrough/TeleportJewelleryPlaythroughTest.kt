package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.teleportjewellery.TeleportJewelleryScript
import org.rsmod.content.quests.xmarksthespot.XMarksTheSpot
import org.rsmod.content.quests.xmarksthespot.XMarksTheSpot.Companion.X_MARKS_THE_SPOT

/**
 * Regression (Ryan): "Rub on a games necklace does nothing". Rubbing teleports and uses a charge;
 * the last charge crumbles. X Marks the Spot only hosts the run.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TeleportJewelleryPlaythroughTest {
    @Test
    fun GameTestState.`rubbing a games necklace teleports and uses a charge`() =
        runPlaythrough(
            playthrough(X_MARKS_THE_SPOT, XMarksTheSpot::class, TeleportJewelleryScript::class) {
                give("necklace_of_minigames_8")
                heldOp("necklace_of_minigames_8", "Rub", options = listOf("Burthorpe"))
                expectCarrying("necklace_of_minigames_7")
                expectNotCarrying("necklace_of_minigames_8")
            }
        )

    @Test
    fun GameTestState.`the last games necklace charge crumbles`() =
        runPlaythrough(
            playthrough(X_MARKS_THE_SPOT, XMarksTheSpot::class, TeleportJewelleryScript::class) {
                give("necklace_of_minigames_1")
                heldOp("necklace_of_minigames_1", "Rub", options = listOf("Burthorpe"))
                expectNotCarrying("necklace_of_minigames_1")
            }
        )
}
