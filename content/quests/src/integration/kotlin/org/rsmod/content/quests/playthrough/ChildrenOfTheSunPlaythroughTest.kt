package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.childrenofthesun.ChildrenOfTheSun
import org.rsmod.content.quests.childrenofthesun.ChildrenOfTheSun.Companion.CHILDREN_OF_THE_SUN

/**
 * Children of the Sun, one step per OSRS Wiki Quick guide step. Noah, Tobyn, the ten square guards
 * and the roof cell are multinpc bases whose visible children carry the ops.
 *
 * The tail (a soft timer that checks the player's distance to a walking guard every tick) is a
 * movement minigame the runner can't drive: the test asserts the tail starts (state 8), then sets
 * the overheard state (10) the successful tail sets.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ChildrenOfTheSunPlaythroughTest {
    @Test
    fun GameTestState.`children of the sun playthrough`() =
        runPlaythrough(
            playthrough(CHILDREN_OF_THE_SUN, ChildrenOfTheSun::class) {
                startAndOverhear()
                // Quick guide 4: Sergeant Tobyn, then mark the four disguised bandits.
                talk("vmq1_guard_sergeant", at = SERGEANT)
                expectState(ChildrenOfTheSun.MARKING)
                for (guard in BANDITS) mark(guard)
                // Quick guide 5: report back; Tobyn takes you to the palace roof.
                talk("vmq1_guard_sergeant")
                expectState(ChildrenOfTheSun.ROOF)
                // Quick guide 6: Prince Itzla questions the bandit, then Tobyn.
                talk("vmq1_itzla", at = ITZLA)
                expectState(ChildrenOfTheSun.ITZLA_LEFT)
                talk("vmq1_guard_sergeant_roof", at = SERGEANT_ROOF)
                expectComplete()
            }
        )

    /** A wrong guard: Tobyn turns the report down, unmarking him and marking the fourth works. */
    @Test
    fun GameTestState.`children of the sun wrong guard marked`() =
        runPlaythrough(
            playthrough(CHILDREN_OF_THE_SUN, ChildrenOfTheSun::class) {
                startAndOverhear()
                talk("vmq1_guard_sergeant", at = SERGEANT)
                mark(1)
                mark(2)
                mark(3)
                mark(8)
                // Four marked: Quest Helper's 14 (report back), even with a wrong guard.
                expectState(ChildrenOfTheSun.REPORT)
                talk("vmq1_guard_sergeant")
                expectState(ChildrenOfTheSun.REPORT)
                npcOp("vmq1_guard_8", "Unmark")
                mark(4)
                talk("vmq1_guard_sergeant")
                expectState(ChildrenOfTheSun.ROOF)
            }
        )

    /** Interruption: walking off during Tobyn's report keeps the marks; talking again works. */
    @Test
    fun GameTestState.`children of the sun close the report then talk again`() =
        runPlaythrough(
            playthrough(CHILDREN_OF_THE_SUN, ChildrenOfTheSun::class) {
                startAndOverhear()
                talk("vmq1_guard_sergeant", at = SERGEANT)
                for (guard in BANDITS) mark(guard)
                talkAndClose("vmq1_guard_sergeant", closeAfter = 1)
                talk("vmq1_guard_sergeant")
                expectState(ChildrenOfTheSun.ROOF)
            }
        )

    /**
     * Ryan's save (b-cots): stuck at 8 with no tail running (lost on logout/restart). Open on the
     * hideout door plays the overheard meeting and sets 10; Tobyn then takes the report.
     */
    @Test
    fun GameTestState.`children of the sun hideout door at state 8 without a tail`() =
        runPlaythrough(
            playthrough(CHILDREN_OF_THE_SUN, ChildrenOfTheSun::class) {
                forceState(ChildrenOfTheSun.TAILING)
                locOp("vmq1_bandit_door", "Open", near = HIDEOUT_DOOR, expectDialogue = true)
                expectState(ChildrenOfTheSun.OVERHEARD)
                talk("vmq1_guard_sergeant", at = SERGEANT)
                expectState(ChildrenOfTheSun.MARKING)
            }
        )

    /**
     * Ryan's real path: Noah starts the tail, a logout drops it (state stays 8, the cots_tail
     * timer may still be set), then the door overhears and nothing flips the state back.
     */
    @Test
    fun GameTestState.`children of the sun hideout door after the tail was lost`() =
        runPlaythrough(
            playthrough(CHILDREN_OF_THE_SUN, ChildrenOfTheSun::class) {
                talk("vmq1_noah", at = NOAH, options = listOf("Yes.", "When will this delegation arrive?"))
                expectState(ChildrenOfTheSun.TAILING)
                relog()
                expectState(ChildrenOfTheSun.TAILING)
                locOp("vmq1_bandit_door", "Open", near = HIDEOUT_DOOR, expectDialogue = true)
                expectState(ChildrenOfTheSun.OVERHEARD)
                idle(5)
                expectState(ChildrenOfTheSun.OVERHEARD)
            }
        )

    /**
     * Ryan (b-cots): at 10 the guards carry no Mark (vmq1_guard_N 0 = hidden in the cache).
     * Tobyn's briefing sets every guard to 1 (Mark); each real Mark op sets 2, Unmark back to 1,
     * then the hand-in sets all to 3 and moves to the roof.
     */
    @Test
    fun GameTestState.`children of the sun mark and unmark set the guard varbits`() =
        runPlaythrough(
            playthrough(CHILDREN_OF_THE_SUN, ChildrenOfTheSun::class) {
                startAndOverhear()
                for (number in 1..10) expectVarbit("vmq1_guard_$number", 0)
                talk("vmq1_guard_sergeant", at = SERGEANT)
                expectState(ChildrenOfTheSun.MARKING)
                for (number in 1..10) expectVarbit("vmq1_guard_$number", 1)
                mark(5)
                expectVarbit("vmq1_guard_5", 2)
                npcOp("vmq1_guard_5", "Unmark", at = GUARDS.getValue(5))
                expectVarbit("vmq1_guard_5", 1)
                for (guard in BANDITS) {
                    mark(guard)
                    expectVarbit("vmq1_guard_$guard", 2)
                }
                for (number in (1..10) - BANDITS.toSet()) expectVarbit("vmq1_guard_$number", 1)
                talk("vmq1_guard_sergeant")
                expectState(ChildrenOfTheSun.ROOF)
                for (number in 1..10) expectVarbit("vmq1_guard_$number", 3)
            }
        )

    /** Quick guide 1-3: Noah or Alina in Varrock Square, then the tail (see the class doc). */
    private fun PlaythroughBuilder.startAndOverhear() {
        talk("vmq1_noah", at = NOAH, options = listOf("Yes.", "When will this delegation arrive?"))
        expectState(ChildrenOfTheSun.TAILING)
        forceState(ChildrenOfTheSun.OVERHEARD)
    }

    /** "Mark" on square guard [number] (1-10). */
    private fun PlaythroughBuilder.mark(number: Int) {
        npcOp("vmq1_guard_$number", "Mark", at = GUARDS.getValue(number))
    }

    private companion object {
        val NOAH = coords("0_50_53_24_36")
        val SERGEANT = coords("0_50_53_11_45")
        val SERGEANT_ROOF = coords("2_50_54_9_14")
        val ITZLA = coords("2_50_54_9_16")

        /** vmq1_bandit_door 3259,3400 (maplocs.py), the hideout south of Aubury's. */
        val HIDEOUT_DOOR = coords("0_50_53_59_8")

        /** Hands on hips, no helmet, mace, leaning (the quest's bandits, 1-based). */
        val BANDITS = ChildrenOfTheSun.BANDITS.map { it + 1 }.sorted()

        val GUARDS =
            mapOf(
                1 to coords("0_50_53_5_34"),
                2 to coords("0_50_53_18_40"),
                3 to coords("0_50_53_45_37"),
                4 to coords("0_50_53_33_33"),
                5 to coords("0_50_53_20_28"),
                6 to coords("0_50_53_28_39"),
                7 to coords("0_50_53_38_36"),
                8 to coords("0_50_53_12_36"),
                9 to coords("0_50_53_14_28"),
                10 to coords("0_50_53_26_23"),
            )
    }
}
