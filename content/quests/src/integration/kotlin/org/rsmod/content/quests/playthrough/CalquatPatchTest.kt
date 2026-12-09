package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.farming.Farming
import org.rsmod.content.skills.farming.FarmingClock
import org.rsmod.content.skills.farming.FarmingHooks
import org.rsmod.map.CoordGrid

/**
 * Tai Bwo Wannai's calquat patch (Wiki "Calquat tree"): rake, plant the sapling (spade), grow
 * (8 x 160 min), check health, pick the six calquat fruit.
 */
@Execution(ExecutionMode.SAME_THREAD) // skews the shared farming clock
class CalquatPatchTest {
    @Test
    fun GameTestState.`calquat tree from sapling to six fruit`() =
        try {
            runPlaythrough(
                playthrough(COOKS_ASSISTANT, CooksAssistant::class, Farming::class) {
                    // Noted gathering (::features, default on) would hand the fruit over noted.
                    server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
                    setLevel("farming", 99)
                    give("rake")
                    give("spade")
                    give("plantpot_calquat_sapling")
                    placeLoc(PATCH_LOC, PATCH)
                    standAt(STAND, teleport = true)
                    server("farming refresh") { player -> FarmingHooks.refresh(player) }
                    locOp(PATCH_LOC, "Rake", near = PATCH, radius = 2)
                    idle(20)
                    useOnLoc("plantpot_calquat_sapling", PATCH_LOC, near = PATCH, radius = 2)
                    idle(5)
                    expectNotCarrying("plantpot_calquat_sapling")
                    expectVarbit(TRANSMIT, 4)
                    server("farming clock +1300 min (calquat: 8 stages x 160)") { player ->
                        FarmingClock.skewMinutes += 1300
                        FarmingHooks.refresh(player)
                    }
                    expectVarbit(TRANSMIT, 34)
                    locOp(PATCH_LOC, "Check-health", near = PATCH, radius = 2)
                    idle(4)
                    expectVarbit(TRANSMIT, 18)
                    server("Karamja Elite: calquat health checked") { p ->
                        check(org.rsmod.api.diaries.AchievementDiaries().isDone(p, org.rsmod.api.diaries.DiaryTask.KaramjaCalquatHealth)) {
                            "Karamja Elite calquat task not done"
                        }
                    }
                    locOp(PATCH_LOC, "Pick-fruit", near = PATCH, radius = 2)
                    idle(25)
                    expectCarrying("calquat_fruit", 6)
                    expectVarbit(TRANSMIT, 12)
                }
            )
        } finally {
            FarmingClock.skewMinutes = 0
        }

    private companion object {
        const val PATCH_LOC = "farming_calquat_tree_patch"
        const val TRANSMIT = "farming_transmit_a"
        /** Map: the calquat patch's SW tile (2795,3100), a 3x3 loc. */
        val PATCH = CoordGrid(2795, 3100, 0)
        val STAND = CoordGrid(2794, 3099, 0)
    }
}
