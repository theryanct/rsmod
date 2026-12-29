package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.lunardiplomacy.LunarDiplomacy
import org.rsmod.content.quests.lunardiplomacy.LunarHooks
import org.rsmod.map.CoordGrid

/**
 * Lunar Diplomacy's dice trial (LunarDiceTrial, bound through [LunarHooks]): the spring platform
 * from the centre to the Ethereal Fluke's island, a roll before talking to him (the Wiki's box),
 * then five called numbers made up by flipping dice (each die flips to its opposite face; fresh
 * dice show 1..6 = 21), and back to the centre platform.
 *
 * The called number is one roll: `random.of(12, 29)`, plus one when at or above the dice's current
 * total. Pins below: 20 (total 21) -> 20; 24 (20) -> 25; 22 (25) -> 22; 22 (22) -> 23; 18 (23)
 * -> 18.
 */
@Execution(ExecutionMode.SAME_THREAD)
class LunarDicePlaythroughTest {

    @Test
    fun GameTestState.`five numbers from the dice send you back to the centre`() =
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
                    "quest_lunar_spring_dice_multi",
                    "Step-on",
                    near = CENTRE_PLATFORM,
                    radius = 2,
                )
                expectNear(ISLAND_SIDE, radius = 2, walkable = true)

                // Before the Fluke has called a number: the Wiki's box, the die stays.
                locOp(DIE + 1 + MULTI, "Roll", near = D1, radius = 1, expectDialogue = true)
                expectVarbit("lunar_quest_dicepos1", 0)

                pinRandom(20)
                talk(FLUKE, at = FLUKE_AT, scripted = true)
                expectVarbit("lunar_dice_curnum", 20)

                // 20: the north-east 4 flips to 3 (21 - 1).
                pinRandom(24)
                locOp(DIE + 4 + MULTI, "Roll", near = D4, radius = 1, expectDialogue = true)
                expectVarbit("lunar_dice_prog", 1)
                expectVarbit("lunar_dice_curnum", 25)

                // 25: the centre-west 1 flips to 6 (20 + 5).
                pinRandom(22)
                locOp(DIE + 1 + MULTI, "Roll", near = D1, radius = 1, expectDialogue = true)
                expectVarbit("lunar_dice_prog", 2)
                expectVarbit("lunar_dice_curnum", 22)

                // 22: the north-west 5 flips to 2 (25 - 3).
                pinRandom(22)
                locOp(DIE + 5 + MULTI, "Roll", near = D5, radius = 1, expectDialogue = true)
                expectVarbit("lunar_dice_prog", 3)
                expectVarbit("lunar_dice_curnum", 23)

                // 23: the south-east 3 flips to 4 (22 + 1).
                pinRandom(18)
                locOp(DIE + 3 + MULTI, "Roll", near = D3, radius = 1, expectDialogue = true)
                expectVarbit("lunar_dice_prog", 4)
                expectVarbit("lunar_dice_curnum", 18)

                // 18: the centre-east 6 flips to 1 (23 - 5): the fifth answer ends the trial.
                locOp(DIE + 6 + MULTI, "Roll", near = D6, radius = 1, expectDialogue = true)
                expectVarbit("lunar_dice_prog", 5)
                expectNear(CENTRE_PLATFORM, radius = 2, walkable = true)
            }
        )

    private companion object {
        val LD = LunarDreamTestScript.LD
        val WAKE = CoordGrid(2074, 3911, 0)
        val CENTRE_PLATFORM = CoordGrid(1751, 5080, 2)
        val CENTRE_SIDE = CoordGrid(1752, 5081, 2) // LunarHooks.Trial.Dice.centre
        /**
         * The trial's start: where strict's own walk to [CENTRE_SIDE] ends (1751,5080), by the platform.
         * [CENTRE_SIDE] itself can't be walked to, so placing the player there dropped strict's PASS
         * (rsmod-backlog#1331).
         */
        val START = CoordGrid(1751, 5080, 2)
        val ISLAND_SIDE = CoordGrid(1734, 5068, 2) // LunarHooks.Trial.Dice.island
        const val FLUKE = "lunar_moon_dream_dice_game_man"
        val FLUKE_AT = CoordGrid(1737, 5068, 2)
        const val DIE = "quest_lunar_dice_"
        const val MULTI = "up_multi"
        val D1 = CoordGrid(1735, 5064, 2)
        val D3 = CoordGrid(1739, 5060, 2)
        val D4 = CoordGrid(1739, 5067, 2)
        val D5 = CoordGrid(1732, 5067, 2)
        val D6 = CoordGrid(1737, 5063, 2)
    }
}
