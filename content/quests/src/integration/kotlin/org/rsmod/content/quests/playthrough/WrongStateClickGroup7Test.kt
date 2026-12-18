package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.scorpioncatcher.ScorpionCatcher
import org.rsmod.content.quests.scorpioncatcher.ScorpionCatcher.Companion.SCORPION_CATCHER
import org.rsmod.content.quests.soulsbane.SoulsBane
import org.rsmod.content.quests.soulsbane.SoulsBane.Companion.SOULS_BANE
import org.rsmod.content.quests.taleoftherighteous.TaleOfTheRighteous
import org.rsmod.content.quests.taleoftherighteous.TaleOfTheRighteous.Companion.TALE_OF_THE_RIGHTEOUS
import org.rsmod.content.quests.taleoftherighteous.TotrPrison
import org.rsmod.map.CoordGrid

/**
 * QH wiring sweep (rsmod-backlog #1085), kind 3, group 7: a click that is wrong for the quest's
 * state used to return silently. Each case clicks before the quest has reached its state (the
 * quest not started) and expects the reply a player sees, not nothing.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WrongStateClickGroup7Test {
    @Test
    fun GameTestState.`scorpion catcher cage on a scorpion too early says nothing happens`() =
        runPlaythrough(
            playthrough(SCORPION_CATCHER, ScorpionCatcher::class) {
                give("scorpioncageempty")
                useOnNpc("scorpioncageempty", "questscorpiona", at = coords("0_44_153_61_4"), expectDialogue = false)
                expectMessage(NOTHING)
                expectCarrying("scorpioncageempty")
            }
        )

    @Test
    fun GameTestState.`souls bane rope on the rift edge too early says nothing happens`() =
        runPlaythrough(
            playthrough(SOULS_BANE, SoulsBane::class) {
                give("rope")
                useOnLoc("rope", "soulbane_falloff2", near = CoordGrid(3310, 3452, 0), radius = 0)
                expectMessage(NOTHING)
                expectCarrying("rope")
            }
        )

    @Test
    fun GameTestState.`souls bane looking in a dark hole too early says nothing happens`() =
        runPlaythrough(
            playthrough(SOULS_BANE, SoulsBane::class) {
                standAt(CoordGrid(3046, 5240, 0), teleport = true)
                locOp("soul_bane_fwall_void6", "Look-inside", near = CoordGrid(3046, 5239, 0), radius = 1)
                expectMessage(NOTHING)
            }
        )

    @Test
    fun GameTestState.`tale of the righteous investigating the skeleton too early says nothing happens`() =
        runPlaythrough(
            playthrough(TALE_OF_THE_RIGHTEOUS, TaleOfTheRighteous::class, TotrPrison::class) {
                standAt(CoordGrid(1576, 10214, 0), teleport = true)
                locOp("shayzienquest_prison_skeleton_main", "Investigate", near = CoordGrid(1576, 10213, 0), radius = 1)
                expectMessage(NOTHING)
            }
        )

    private companion object {
        const val NOTHING = "Nothing interesting happens."
    }
}
