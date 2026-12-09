package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.skillXpRate
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.xplamps.XpLampScript
import org.rsmod.content.quests.xmarksthespot.XMarksTheSpot
import org.rsmod.content.quests.xmarksthespot.XMarksTheSpot.Companion.X_MARKS_THE_SPOT

/**
 * Regression (Ryan, live b77): rubbing a lamp opened `xpreward`, but Confirm granted nothing. The
 * picker's Confirm is a client resume_pausebutton on `xpreward:universe` (sub = skill key - 1,
 * Fishing = 14), so the lamp must wait for it. X Marks the Spot only hosts the run (its antique
 * lamp, 300 XP).
 */
@Execution(ExecutionMode.SAME_THREAD)
class XpLampPlaythroughTest {
    @Test
    fun GameTestState.`rubbing a lamp and confirming fishing uses the lamp`() {
        runPlaythrough(
            playthrough(X_MARKS_THE_SPOT, XMarksTheSpot::class, XpLampScript::class) {
                give("cluequest_lamp")
                heldOp("cluequest_lamp", "Rub", settle = false)
                pauseButton("xpreward:universe", FISHING_SUB)
                expectNotCarrying("cluequest_lamp")
            }
        )
    }

    /** 3 Nov 2026 quest lamps (Wiki): 500 XP in any skill. */
    @Test
    fun GameTestState
        .`the Romeo and Juliet, Shield of Arrav and Ernest lamps give 500 xp in any skill`() {
        for (lamp in listOf("randj_lamp", "soa_lamp", "ernest_chicken_lamp")) {
            rubAndPick(lamp, COOKING_SUB, "cooking", gained = 500, consumed = true)
        }
    }

    /** 3 Nov 2026 quest lamps (Wiki): 1,000 XP in any combat skill, including Prayer. */
    @Test
    fun GameTestState
        .`the Demon Slayer and Black Knights' Fortress lamps give 1000 xp in prayer, times its rate`() {
        for (lamp in listOf("demon_slayer_lamp", "bkf_lamp")) {
            rubAndPick(lamp, PRAYER_SUB, "prayer", gained = 1_000, consumed = true)
        }
    }

    @Test
    fun GameTestState
        .`the Demon Slayer and Black Knights' Fortress lamps refuse a non-combat skill`() {
        for (lamp in listOf("demon_slayer_lamp", "bkf_lamp")) {
            rubAndPick(lamp, FISHING_SUB, "fishing", gained = 0, consumed = false)
        }
    }

    private fun GameTestState.rubAndPick(
        lamp: String,
        sub: Int,
        stat: String,
        gained: Int,
        consumed: Boolean,
    ) {
        var before = 0
        runPlaythrough(
            playthrough(X_MARKS_THE_SPOT, XMarksTheSpot::class, XpLampScript::class) {
                give(lamp)
                server("$stat xp before") { player -> before = player.statMap.getXP(statOf(stat)) }
                heldOp(lamp, "Rub", settle = false)
                pauseButton("xpreward:universe", sub)
                if (consumed) expectNotCarrying(lamp) else expectCarrying(lamp)
                server("$lamp gives $gained $stat xp") { player ->
                    // Lamps keep the per-skill multiplier (Ryan 12-09: Prayer 10x applies to lamps
                    // too).
                    val expected =
                        (gained * player.skillXpRate(statOf(stat)) * player.globalXpRate).toInt()
                    val now = player.statMap.getXP(statOf(stat))
                    check(now - before == expected) {
                        "$lamp: $stat xp ${now - before}, expected $expected ($gained x rate)"
                    }
                }
            }
        )
    }

    private fun statOf(name: String) =
        when (name) {
            "cooking" -> stats.cooking
            "prayer" -> stats.prayer
            else -> stats.fishing
        }

    private companion object {
        const val FISHING_SUB = 14
        /** Sub = the skill's enum 681 key - 1: Prayer 7, Cooking 16. */
        const val PRAYER_SUB = 6
        const val COOKING_SUB = 15
    }
}
