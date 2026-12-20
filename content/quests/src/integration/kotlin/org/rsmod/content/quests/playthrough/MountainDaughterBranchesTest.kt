package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.fremenniktrials.FremennikTrials.Companion.FREMENNIK_TRIALS
import org.rsmod.content.quests.mountaindaughter.MountainDaughter
import org.rsmod.content.quests.mountaindaughter.MountainDaughter.Companion.MOUNTAIN_DAUGHTER

/**
 * Mountain Daughter's Fremennik Trials branches (Wiki transcript): Ragnar's "What do you mean, my
 * kind?" ({{Tcond|Before/After The Fremennik Trials}}) and Hamal's after-quest greeting
 * (completed / not completed with the trials' start requirements / without them).
 *
 * Its own class, not MountainDaughterPlaythroughTest: InterruptionTest sweeps every enabled test
 * there, and these assert the text of one uninterrupted chat.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MountainDaughterBranchesTest {
    @Test
    fun GameTestState.`ragnar before the fremennik trials`() =
        runPlaythrough(
            playthrough(MOUNTAIN_DAUGHTER, MountainDaughter::class, TempSpawnsScript::class) {
                forceState(MountainDaughter.STARTED)
                talk("mdaughter_ragnar", at = RAGNAR, options = listOf(MY_KIND))
                expectHeard("Oh, that kind...")
                expectNotHeard("I'm a Fremennik you know.")
            }
        )

    @Test
    fun GameTestState.`ragnar after the fremennik trials`() =
        runPlaythrough(
            playthrough(MOUNTAIN_DAUGHTER, MountainDaughter::class, TempSpawnsScript::class) {
                completeOtherQuest(FREMENNIK_TRIALS)
                forceState(MountainDaughter.STARTED)
                talk("mdaughter_ragnar", at = RAGNAR, options = listOf(MY_KIND))
                expectHeard("I'm a Fremennik you know.")
                expectHeard("Okay, okay, you made your point!")
                expectNotHeard("Oh, that kind...")
            }
        )

    @Test
    fun GameTestState.`hamal after the quest, trials completed`() =
        runPlaythrough(
            playthrough(MOUNTAIN_DAUGHTER, MountainDaughter::class, TempSpawnsScript::class) {
                completeOtherQuest(FREMENNIK_TRIALS)
                forceState(MountainDaughter.COMPLETE)
                talk("mdaughter_hamal", at = HAMAL, options = listOf(LEAVE))
                expectHeard(TRIALS_DONE)
                expectNotHeard(TRIALS_CAN_START)
                expectNotHeard(TRIALS_SOME_TIME)
            }
        )

    @Test
    fun GameTestState.`hamal after the quest, trials not completed`() =
        runPlaythrough(
            playthrough(MOUNTAIN_DAUGHTER, MountainDaughter::class, TempSpawnsScript::class) {
                forceState(MountainDaughter.COMPLETE)
                talk("mdaughter_hamal", at = HAMAL, options = listOf(LEAVE))
                expectHeard(TRIALS_SOME_TIME)
                expectNotHeard(TRIALS_DONE)
                expectNotHeard(TRIALS_CAN_START)
                // With the trials' start requirements (40 Crafting, 40 Woodcutting, 25 Fletching).
                setLevel("crafting", 40)
                setLevel("woodcutting", 40)
                setLevel("fletching", 25)
                talk("mdaughter_hamal", options = listOf(LEAVE))
                expectHeard(TRIALS_CAN_START)
                expectNotHeard(TRIALS_DONE)
                expectNotHeard(TRIALS_SOME_TIME)
            }
        )

    private companion object {
        val HAMAL = coords("0_43_57_57_25")
        val RAGNAR = coords("0_43_57_13_28")

        const val MY_KIND = "What do you mean, my kind?"
        const val LEAVE = "Well, I must be off again."
        const val TRIALS_DONE = "The council of Rellekka was wise to make you an honourary Fremennik."
        const val TRIALS_CAN_START = "Perhaps you should seek to become an honourary Fremennik"
        const val TRIALS_SOME_TIME = "I'm sure that you will be able to complete your Fremennik trials some time."
    }
}
