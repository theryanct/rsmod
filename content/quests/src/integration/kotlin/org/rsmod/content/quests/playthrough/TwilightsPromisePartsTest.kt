package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.childrenofthesun.ChildrenOfTheSun.Companion.CHILDREN_OF_THE_SUN
import org.rsmod.content.quests.twilightspromise.TwilightsPromise
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.TWILIGHTS_PROMISE
import org.rsmod.map.CoordGrid

/**
 * Twilight's Promise's parts ("twilights_promise" spec), each on its own: the citizen's pocket before Arrun and Claudia
 * ask for the amulet, and the amulet used on Claudia (not only talked over). Mezan's prayer is the boss toolkit's
 * prayer_switch (BossStreakPrayerTest); the whole quest is [TwilightsPromisePlaythroughTest].
 */
@Execution(ExecutionMode.SAME_THREAD)
class TwilightsPromisePartsTest {
    /** Before the knights ask for it, the citizen has nothing to steal. */
    @Test
    fun GameTestState.`the citizen's pocket is empty before the knights ask`() =
        runPlaythrough(
            playthrough(TWILIGHTS_PROMISE, TwilightsPromise::class) {
                completeOtherQuest(CHILDREN_OF_THE_SUN)
                forceState(TwilightsPromise.KNIGHTS)
                standAt(CITIZEN.translate(1, 0), teleport = true)
                npcOp("vmq2_citizen", "Pickpocket", at = CITIZEN, expectDialogue = false)
                expectMessage("You can't find anything worth stealing.")
                expectNotCarrying("vmq2_amulet")
                expectVarbit("vmq2_bazaar_knights", 0)
            }
        )

    /** Using the amulet on Claudia hands it in, as talking to either knight does. */
    @Test
    fun GameTestState.`the amulet used on claudia hands it in`() =
        runPlaythrough(
            playthrough(TWILIGHTS_PROMISE, TwilightsPromise::class) {
                completeOtherQuest(CHILDREN_OF_THE_SUN)
                forceState(TwilightsPromise.KNIGHTS)
                setVarbit("vmq2_bazaar_knights", 2)
                give("vmq2_amulet")
                standAt(CLAUDIA.translate(1, 0), teleport = true)
                useOnNpc("vmq2_amulet", "vmq2_knight_2_bazaar", at = CLAUDIA)
                expectNotCarrying("vmq2_amulet")
                expectVarbit("vmq2_bazaar_knights", TwilightsPromise.TASK_DONE)
                expectState(TwilightsPromise.KNIGHTS + 2)
            }
        )

    private companion object {
        val CITIZEN = CoordGrid(1686, 3109, 0)
        val CLAUDIA = CoordGrid(1682, 3104, 0)
    }
}
