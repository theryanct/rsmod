package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.skillXpRate
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.xplamps.XpLampScript
import org.rsmod.content.quests.framework.SpadeDig
import org.rsmod.content.quests.xmarksthespot.XMarksTheSpot
import org.rsmod.content.quests.xmarksthespot.XMarksTheSpot.Companion.X_MARKS_THE_SPOT
import org.rsmod.map.CoordGrid

/**
 * Regression (Ryan, live b77): rubbing a lamp opened `xpreward`, but Confirm granted nothing. The
 * picker's Confirm is a client resume_pausebutton on `xpreward:universe` (sub = skill key - 1,
 * Fishing = 14), so the lamp must wait for it. X Marks the Spot hosts the run: the quest is played
 * through (as XMarksTheSpotPlaythroughTest does) and its antique lamp (300 XP) is the reward.
 */
@Execution(ExecutionMode.SAME_THREAD)
class XpLampPlaythroughTest {
    @Test
    fun GameTestState.`rubbing a lamp and confirming fishing uses the lamp`() {
        runPlaythrough(
            playthrough(X_MARKS_THE_SPOT, XMarksTheSpot::class, SpadeDig::class, XpLampScript::class) {
                earnAntiqueLamp()
                heldOp("cluequest_lamp", "Rub", settle = false)
                pauseButton("xpreward:universe", FISHING_SUB)
                expectNotCarrying("cluequest_lamp")
            }
        )
    }

    /** 3 Nov 2026 quest lamps (Wiki): 500 XP in any skill. */
    @Test
    fun GameTestState
        .`the romeo and juliet, shield of arrav and ernest lamps give 500 xp in any skill`() {
        for (lamp in listOf("randj_lamp", "soa_lamp", "ernest_chicken_lamp")) {
            rubAndPick(lamp, COOKING_SUB, "cooking", gained = 500, consumed = true)
        }
    }

    /** 3 Nov 2026 quest lamps (Wiki): 1,000 XP in any combat skill, including Prayer. */
    @Test
    fun GameTestState
        .`the demon slayer and black knights' fortress lamps give 1000 xp in prayer, times its rate`() {
        for (lamp in listOf("demon_slayer_lamp", "bkf_lamp")) {
            rubAndPick(lamp, PRAYER_SUB, "prayer", gained = 1_000, consumed = true)
        }
    }

    @Test
    fun GameTestState
        .`the demon slayer and black knights' fortress lamps refuse a non-combat skill`() {
        for (lamp in listOf("demon_slayer_lamp", "bkf_lamp")) {
            rubAndPick(lamp, FISHING_SUB, "fishing", gained = 0, consumed = false)
        }
    }

    /**
     * X Marks the Spot to complete, as XMarksTheSpotPlaythroughTest plays it: Veos, the four dig
     * sites, the casket to Veos at Port Sarim. The reward includes the antique lamp.
     */
    private fun PlaythroughBuilder.earnAntiqueLamp() {
        // Veos's multinpc varbits, as the quest's login sync sets them (Lumbridge 2, Port Sarim 3).
        setVarbit("veos_lumbridge_vis", 2)
        setVarbit("veos_sarim_vis", 3)
        give("spade")
        talk("veos_lumbridge", at = VEOS_LUMBRIDGE, options = listOf("Can I help?"))
        expectState(1)
        standAt(DIG_BOB)
        heldOp("spade", "Dig")
        expectState(2)
        standAt(DIG_CASTLE)
        heldOp("spade", "Dig")
        expectState(3)
        standAt(DIG_ORB)
        heldOp("cluequest_clue3", "Feel")
        heldOp("spade", "Dig")
        expectState(4)
        standAt(DIG_PIGPEN)
        heldOp("spade", "Dig", expectDialogue = true)
        expectCarrying("cluequest_casket")
        talk("veos_sarim", at = VEOS_SARIM)
        expectComplete()
        expectCarrying("cluequest_lamp")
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
                    // Lamps keep the per-skill multiplier (Ryan 12-09, when Prayer was 10x: a skill's
                    // rate applies to lamps too; every default is 1x since rsmod-backlog#117).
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
        /** Veos in the Sheared Ram (Quest Helper 3228,3242). */
        val VEOS_LUMBRIDGE = coords("0_50_50_28_42")
        /** Veos on the Port Sarim pier (quests npcs.toml `veos_sarim` spawn). */
        val VEOS_SARIM = coords("0_47_50_46_53")
        /* OSRS Wiki "Map:X Marks the Spot" pins (the quest's dig spots). */
        val DIG_BOB = CoordGrid(3230, 3210, 0)
        val DIG_CASTLE = CoordGrid(3203, 3212, 0)
        val DIG_ORB = CoordGrid(3108, 3264, 0)
        val DIG_PIGPEN = CoordGrid(3077, 3260, 0)

        const val FISHING_SUB = 14
        /** Sub = the skill's enum 681 key - 1: Prayer 7, Cooking 16. */
        const val PRAYER_SUB = 6
        const val COOKING_SUB = 15
    }
}
