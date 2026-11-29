package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.xplamps.XpLampScript
import org.rsmod.content.quests.xmarksthespot.XMarksTheSpot
import org.rsmod.content.quests.xmarksthespot.XMarksTheSpot.Companion.X_MARKS_THE_SPOT

/**
 * Regression (Ryan, live b77): rubbing a lamp opened `xpreward`, but Confirm granted nothing. The
 * picker's Confirm is a client resume_pausebutton on `xpreward:universe` (sub = skill key - 1,
 * Fishing = 14), so the lamp must wait for it. X Marks the Spot only hosts the run (its antique
 * lamp, 300 XP).
 */
@Execution(ExecutionMode.SAME_THREAD)
class XpLampPlaythroughTest {
    @Test
    fun GameTestState.`rubbing a lamp and confirming fishing uses the lamp`() {
        runPlaythrough(
            playthrough(X_MARKS_THE_SPOT, XMarksTheSpot::class, XpLampScript::class) {
                give("cluequest_lamp")
                heldOp("cluequest_lamp", "Rub", settle = false)
                pauseButton("xpreward:universe", FISHING_SUB)
                expectNotCarrying("cluequest_lamp")
            }
        )
    }

    private companion object {
        const val FISHING_SUB = 14
    }
}
