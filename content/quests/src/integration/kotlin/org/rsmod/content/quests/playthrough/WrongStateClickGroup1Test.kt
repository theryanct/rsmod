package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.biohazard.Biohazard.Companion.BIOHAZARD
import org.rsmod.content.quests.biohazard.Biohazard
import org.rsmod.content.quests.cabinfever.CabinFever
import org.rsmod.content.quests.cabinfever.CabinFever.Companion.CABIN_FEVER
import org.rsmod.map.CoordGrid

/**
 * QH wiring sweep (rsmod-backlog #1085), kind 3, group 1: a click that is wrong for the quest's
 * state used to return silently. Each case clicks before the quest has reached its state (the
 * quest not started) and expects the reply a player sees, not nothing.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WrongStateClickGroup1Test {
    @Test
    fun GameTestState.`biohazard apple on the mourner cauldron too early says nothing happens`() =
        runPlaythrough(
            playthrough(BIOHAZARD, Biohazard::class) {
                give("rottenapples")
                useOnLoc("rottenapples", "mournercauldron", near = CoordGrid(2543, 3332, 0), radius = 1)
                expectMessage(NOTHING)
                expectCarrying("rottenapples")
            }
        )

    @Test
    fun GameTestState.`cabin fever fuse on the enemy barrel too early says nothing happens`() =
        runPlaythrough(
            playthrough(CABIN_FEVER, CabinFever::class) {
                give("fever_fuse")
                useOnLoc("fever_fuse", "fever_multi_gunpowder_barrel", near = ENEMY_POWDER)
                expectMessage(NOTHING)
                expectCarrying("fever_fuse")
            }
        )

    @Test
    fun GameTestState.`cabin fever tinderbox on the enemy fuse too early says nothing happens`() =
        runPlaythrough(
            playthrough(CABIN_FEVER, CabinFever::class) {
                give("fever_tinderbox")
                useOnLoc("fever_tinderbox", "fever_multi_fuse_2", near = ENEMY_FUSE)
                expectMessage(NOTHING)
            }
        )

    private companion object {
        const val NOTHING = "Nothing interesting happens."
        val ENEMY_POWDER = CoordGrid(1822, 4831, 1)
        val ENEMY_FUSE = CoordGrid(1824, 4831, 1)
    }
}
