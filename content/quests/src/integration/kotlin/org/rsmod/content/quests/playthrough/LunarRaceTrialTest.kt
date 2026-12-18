package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.lunardiplomacy.LunarDiplomacy
import org.rsmod.content.quests.lunardiplomacy.LunarHooks
import org.rsmod.map.CoordGrid

/**
 * Lunar Diplomacy's race trial (LunarRaceTrial, bound through [LunarHooks] by the dream's test
 * script): a hurdle before talking to the Ethereal Expert shows the Wiki's box; "Ok." starts the
 * race; four hurdles at a run and the far end first win it (`lunar_skill_prog` 1, back to the
 * centre with the lesson to tell). Standing still lets the Expert walk his lane to the end first:
 * the race is lost and you are back at the start line.
 */
@Execution(ExecutionMode.SAME_THREAD)
class LunarRaceTrialTest {
    // The dream's one test binding (a second PluginScript binding LunarHooks would bind it twice:
    // the strict scope starts every PluginScript on the test classpath).
    @Test
    fun GameTestState.`jump the four hurdles and beat the Ethereal Expert to the end`() =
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
                setLevel("agility", 99) // the hurdles never fail at 99 (authored roll)
                setVarp("option_run", 1) // Wiki quick guide: "Turn on run"
                standAt(ISLAND, teleport = true)
                // Before talking to him: the Wiki's box, and no jump.
                locOp(
                    "lunar_dream_hurdles",
                    "Jump-over",
                    near = HURDLES[0].first,
                    radius = 1,
                    from = HURDLES[0].second,
                    expectDialogue = true,
                )
                expectNear(HURDLES[0].second, radius = 0)
                talk("lunar_moon_dream_power_game_man", options = listOf("Ok."), at = EXPERT)
                idle(COUNTDOWN_TICKS) // "On your marks!", "Get set!", "Go !!!"
                expectVarbit("lunar_skill_intro", 1)
                for ((hurdle, south) in HURDLES) {
                    // Radius 1: the test world finds an already-copied hurdle within the
                    // radius first (the hurdles are 5-6 tiles apart).
                    locOp(
                        "lunar_dream_hurdles",
                        "Jump-over",
                        near = hurdle,
                        radius = 1,
                        from = south,
                    )
                    expectNear(south.translateZ(2), radius = 0)
                }
                // Over the line first: "Winning the race" (I won! / Noooo! How could you beat
                // me? / Very well. / I'm just making the most... / True. ... Now be gone!), then
                // back to the centre. Clicked through page by page: the win moves the player, so
                // standAt's arrival check can't own the dialogue.
                standAt(FINISH)
                idle(2)
                for (side in WIN_PAGES) pauseButton("$side:continue", -1)
                expectVarbit("lunar_skill_prog", 1)
                expectVarbit("lunar_spoken_centre", 1)
                expectVarbit("lunar_skill_intro", 0)
                expectNear(CENTRE_LANDING, radius = 1)
            }
        )

    @Test
    fun GameTestState.`the Ethereal Expert wins if you stand still`() =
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
                standAt(ISLAND, teleport = true)
                talk("lunar_moon_dream_power_game_man", options = listOf("Ok."), at = EXPERT)
                idle(COUNTDOWN_TICKS)
                expectVarbit("lunar_skill_intro", 1)
                idle(LOSE_TICKS)
                expectVarbit("lunar_skill_intro", 0)
                expectVarbit("lunar_skill_prog", 0)
                expectNear(START, radius = 0)
            }
        )

    /**
     * A failed hurdle (Wiki: "Failing to jump over them deals 8 damage.") hurts at the shock, not
     * after the jump's 2-tick delay: a queued hit waited out that delay (the op runs on the first of
     * the 2 ticks locOp(settle = false) ticks; the queued hit landed on the third at the earliest).
     */
    @Test
    fun GameTestState.`a failed hurdle deals 8 damage at the shock`() =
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
                setLevel("agility", 1)
                setLevel("hitpoints", HP)
                standAt(ISLAND, teleport = true)
                talk("lunar_moon_dream_power_game_man", options = listOf("Ok."), at = EXPERT)
                idle(COUNTDOWN_TICKS)
                expectVarbit("lunar_skill_intro", 1)
                // The success roll is the hurdle's first roll: 0.99 fails the ~50% level-1 chance.
                pinRandom(99)
                locOp(
                    "lunar_dream_hurdles",
                    "Jump-over",
                    near = HURDLES[0].first,
                    radius = 1,
                    from = HURDLES[0].second,
                    settle = false,
                )
                server("the hurdle's 8 damage landed with the shock") { player ->
                    check(player.hitpoints == HP - FAIL_DAMAGE) {
                        "hp ${player.hitpoints}, expected ${HP - FAIL_DAMAGE}; delayed=${player.isDelayed}"
                    }
                }
            }
        )

    private companion object {
        const val HP = 99
        /** LunarRaceTrial FAIL_DAMAGE (Wiki: "Failing to jump over them deals 8 damage."). */
        const val FAIL_DAMAGE = 8
        val LD = LunarDreamTestScript.LD
        val WAKE = CoordGrid(2074, 3911, 0)
        val ISLAND = CoordGrid(1786, 5080, 2)
        val EXPERT = CoordGrid(1787, 5079, 2)
        val START = CoordGrid(1785, 5080, 2)
        val FINISH = CoordGrid(1787, 5106, 2)
        val CENTRE_LANDING = CoordGrid(1769, 5088, 2)

        /** Each hurdle (3x1, rotation 2) and the course tile south of its middle. */
        val HURDLES =
            listOf(
                CoordGrid(1786, 5085, 2) to CoordGrid(1787, 5084, 2),
                CoordGrid(1784, 5091, 2) to CoordGrid(1785, 5090, 2),
                CoordGrid(1786, 5096, 2) to CoordGrid(1787, 5095, 2),
                CoordGrid(1784, 5101, 2) to CoordGrid(1785, 5100, 2),
            )

        /** The win's speakers in order: the player on the right, the Expert on the left. */
        val WIN_PAGES = listOf("chat_right", "chat_left", "chat_left", "chat_right", "chat_left")

        const val COUNTDOWN_TICKS = 6
        const val LOSE_TICKS = 50
    }
}
