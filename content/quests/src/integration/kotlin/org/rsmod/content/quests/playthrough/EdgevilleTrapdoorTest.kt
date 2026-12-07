package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.priestinperil.PriestInPeril
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.map.CoordGrid

/**
 * The generic `trapdoor` (1579) away from Priest in Peril's temple: PiP binds it globally, and
 * Edgeville's said "The trapdoor won't budge." (Ryan 12-06). Open, Climb-down, land in the
 * Edgeville Dungeon beside its ladder.
 */
@Execution(ExecutionMode.SAME_THREAD)
class EdgevilleTrapdoorTest {
    @Test
    fun GameTestState.`the edgeville trapdoor opens and leads into the dungeon`() =
        runPlaythrough(
            playthrough(PRIEST_IN_PERIL, PriestInPeril::class) {
                standAt(TRAPDOOR.translate(0, 1), teleport = true)
                locOp("trapdoor", "Open", near = TRAPDOOR, radius = 0)
                // Climb-down needs the opened loc (trapdoor_open) there.
                locOp("trapdoor_open", "Climb-down", near = TRAPDOOR, radius = 0)
                expectNear(DUNGEON_LADDER, radius = 2, walkable = true)
            }
        )

    private companion object {
        val TRAPDOOR = CoordGrid(3097, 3468, 0)
        /** ladder_from_cellar, the way back up. */
        val DUNGEON_LADDER = CoordGrid(3097, 9867, 0)
    }
}
