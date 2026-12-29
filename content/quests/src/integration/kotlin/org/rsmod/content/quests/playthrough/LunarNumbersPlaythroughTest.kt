package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.lunardiplomacy.LunarDiplomacy
import org.rsmod.content.quests.lunardiplomacy.LunarHooks
import org.rsmod.map.CoordGrid

/**
 * Lunar Diplomacy's Numbers trial (LunarNumbersTrial, bound through [LunarHooks]): the spring
 * platform to the Ethereal Numerator's island, a press before talking (the Wiki's box), the first
 * sequence, one wrong press (a new sequence, no progress lost), then six sequences (Quest Helper's
 * `lunar_num_curseq` answer key) and back to the centre with the lesson to tell.
 */
@Execution(ExecutionMode.SAME_THREAD)
class LunarNumbersPlaythroughTest {

    @Test
    fun GameTestState.`six number sequences finish the Numerator's trial`() =
        runPlaythrough(
            playthrough(LD, LunarDiplomacy::class, LunarDreamTestScript::class) {
                expectLoginRelocation(
                    1720..1845,
                    5050..5120,
                    WAKE,
                    "Wiki: logging out wakes you",
                    level = 2,
                )
                forceState(LunarHooks.TRIALS)
                standAt(START, teleport = true)
                locOp(
                    "quest_lunar_spring_numbers_multi",
                    "Step-on",
                    near = CENTRE_PLATFORM,
                    radius = 2,
                )
                expectNear(ISLAND_SIDE, radius = 2)

                // Before talking: the Wiki's box, nothing starts.
                press(0)
                expectVarbit("lunar_num_intro", 0)

                pinRandom(0) // curseq 0: 1, 3, 5 -> 7, 9
                talk(NUMERATOR, at = NUMERATOR_AT, scripted = true)
                expectVarbit("lunar_num_intro", 1)
                expectVarbit("lunar_num_curseq", 0)
                expectVarbit("lunar_pt3_num_seq_n", 0)

                // Wrong (7 is right): a new sequence, nothing lost.
                pinRandom(5) // curseq 5: 1, 2, 3 -> 4, 5
                press(1)
                expectVarbit("lunar_num_curseq", 5)
                expectVarbit("lunar_pt3_num_seq_n", 0)
                expectVarbit("lunar_num_prog", 0)

                // Six sequences: (curseq answer, next curseq rolled on completion).
                val plan =
                    listOf(
                        Triple(4, 5, 4), // 1, 2, 3 -> 4, 5; next 8, 6, 4
                        Triple(2, 0, 7), // 8, 6, 4 -> 2, 0; next 1, 1, 2, 2, 3
                        Triple(3, 4, 13), // -> 3, 4; next 7, 3, 6, 2
                        Triple(5, 1, 11), // -> 5, 1; next 2, 3, 5, 6
                        Triple(8, 9, 3), // -> 8, 9; next 1, 1, 1, 2, 1, 3, 1, 4
                    )
                for ((i, step) in plan.withIndex()) {
                    val (first, second, next) = step
                    press(first)
                    expectVarbit("lunar_pt3_num_seq_n", 1)
                    pinRandom(next)
                    press(second)
                    expectVarbit("lunar_num_prog", i + 1)
                    expectVarbit("lunar_num_curseq", next)
                    expectVarbit("lunar_pt3_num_seq_n", 0)
                }
                // The sixth (curseq 3: -> 1, 5) finishes: back to the centre platform's side.
                press(1)
                expectVarbit("lunar_pt3_num_seq_n", 1)
                press(5)
                expectVarbit("lunar_num_prog", 6)
                expectVarbit("lunar_spoken_centre", 1)
                expectNear(CENTRE_PLATFORM, radius = 2, walkable = true)
            }
        )

    private fun PlaythroughBuilder.press(digit: Int) {
        locOp(
            "lunar_dream_number_$digit",
            "Press",
            near = PADS[digit],
            radius = 1,
            expectDialogue = true,
        )
    }

    private companion object {
        val LD = LunarDreamTestScript.LD
        val WAKE = CoordGrid(2074, 3911, 0)
        const val NUMERATOR = "lunar_moon_dream_numbers_game_man"
        val NUMERATOR_AT = CoordGrid(1786, 5066, 2)
        val CENTRE_PLATFORM = CoordGrid(1768, 5080, 2)
        val CENTRE_SIDE =
            CoordGrid(1767, 5081, 2) // LunarHooks.Trial.centre: a step towards the centre
        /**
         * The trial's start: where strict's own walk to [CENTRE_SIDE] ends (1766,5082), two tiles from the
         * platform. [CENTRE_SIDE] itself can't be walked to, so placing the player there dropped strict's
         * PASS (rsmod-backlog#1331).
         */
        val START = CoordGrid(1766, 5082, 2)
        val ISLAND_SIDE = CoordGrid(1788, 5066, 2) // LunarHooks.Trial.island
        val PADS =
            listOf(
                CoordGrid(1783, 5062, 2),
                CoordGrid(1786, 5065, 2),
                CoordGrid(1787, 5063, 2),
                CoordGrid(1786, 5061, 2),
                CoordGrid(1784, 5060, 2),
                CoordGrid(1781, 5061, 2),
                CoordGrid(1780, 5063, 2),
                CoordGrid(1781, 5065, 2),
                CoordGrid(1782, 5066, 2),
                CoordGrid(1784, 5067, 2),
            )
    }
}
