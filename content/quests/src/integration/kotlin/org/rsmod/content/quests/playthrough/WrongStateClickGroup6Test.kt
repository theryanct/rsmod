package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.ratcatchers.Ratcatchers
import org.rsmod.content.quests.ratcatchers.Ratcatchers.Companion.RATCATCHERS
import org.rsmod.content.quests.ratcatchers.RatcatchersMansion
import org.rsmod.map.CoordGrid

/**
 * QH wiring sweep (rsmod-backlog #1085), kind 3, group 6: a click that is wrong for the quest's
 * state used to return silently. Each case clicks before the quest has reached its state (the
 * quest not started) and expects the reply a player sees, not nothing.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WrongStateClickGroup6Test {
    @Test
    fun GameTestState.`ratcatchers climbing the mansion trellis too early says nothing happens`() =
        runPlaythrough(
            playthrough(RATCATCHERS, Ratcatchers::class, RatcatchersMansion::class) {
                standAt(CoordGrid(2844, 5106, 0), teleport = true)
                locOp("vc_trellis_base", "Climb-up", near = CoordGrid(2844, 5105, 0), radius = 1)
                expectMessage(NOTHING)
            }
        )

    private companion object {
        const val NOTHING = "Nothing interesting happens."
    }
}
