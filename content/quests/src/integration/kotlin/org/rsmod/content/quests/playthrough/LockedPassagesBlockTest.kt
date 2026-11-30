package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.fenkenstrain.CreatureOfFenkenstrain
import org.rsmod.content.quests.fenkenstrain.CreatureOfFenkenstrain.Companion.CREATURE_OF_FENKENSTRAIN
import org.rsmod.map.CoordGrid

/**
 * QUEST BLOCK 5 (LockedPassages), example: Creature of Fenkenstrain's Gardener's shed. Locked
 * without the key (the Wiki event, door stays shut); Open while carrying the key, or Use the key
 * on the door, unlocks it for good.
 */
@Execution(ExecutionMode.SAME_THREAD)
class LockedPassagesBlockTest {
    @Test
    fun GameTestState.`the shed is locked without the key`() =
        runPlaythrough(
            playthrough(CREATURE_OF_FENKENSTRAIN, CreatureOfFenkenstrain::class) {
                locOp("fenk_shed_door", "Open", near = SHED, radius = RADIUS, expectDialogue = true)
                expectVarbit("fenk_unlocked_shed", 0)
            }
        )

    @Test
    fun GameTestState.`opening the shed while carrying the key unlocks it`() =
        runPlaythrough(
            playthrough(CREATURE_OF_FENKENSTRAIN, CreatureOfFenkenstrain::class) {
                give("fenk_shed_key")
                locOp("fenk_shed_door", "Open", near = SHED, radius = RADIUS)
                expectVarbit("fenk_unlocked_shed", 1)
            }
        )

    /** Use-key-on-door was "Nothing interesting happens" before the block. */
    @Test
    fun GameTestState.`using the key on the shed door unlocks it`() =
        runPlaythrough(
            playthrough(CREATURE_OF_FENKENSTRAIN, CreatureOfFenkenstrain::class) {
                give("fenk_shed_key")
                useOnLoc("fenk_shed_key", "fenk_shed_door", near = SHED, radius = RADIUS)
                expectVarbit("fenk_unlocked_shed", 1)
            }
        )

    private companion object {
        /** Fenkenstrain's castle grounds (the runner reports the nearest real door if off). */
        val SHED = CoordGrid(3550, 3535, 0)
        const val RADIUS = 40
    }
}
