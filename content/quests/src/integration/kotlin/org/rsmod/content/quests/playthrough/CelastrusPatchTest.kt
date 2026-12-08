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
 * The Farming Guild's celastrus patch (Wiki "Celastrus tree"): rake, plant the sapling (spade),
 * grow (5 x 160 min), check health, harvest 3 bark with an axe (no regrowth), chop the empty
 * tree and clear the stump.
 */
@Execution(ExecutionMode.SAME_THREAD) // skews the shared farming clock
class CelastrusPatchTest {
    @Test
    fun GameTestState.`celastrus tree from sapling to bark and stump`() =
        try {
            runPlaythrough(
                playthrough(COOKS_ASSISTANT, CooksAssistant::class, Farming::class) {
                    // Noted gathering (::features, default on) would hand the bark over noted.
                    server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
                    setLevel("farming", 99)
                    setLevel("woodcutting", 99)
                    give("rake")
                    give("spade")
                    give("bronze_axe")
                    give("plantpot_celastrus_tree_sapling")
                    placeLoc(PATCH_LOC, PATCH)
                    standAt(STAND, teleport = true)
                    server("farming refresh") { player -> FarmingHooks.refresh(player) }
                    locOp(PATCH_LOC, "Rake", near = PATCH, radius = 2)
                    idle(20)
                    useOnLoc("plantpot_celastrus_tree_sapling", PATCH_LOC, near = PATCH, radius = 2)
                    idle(5)
                    expectNotCarrying("plantpot_celastrus_tree_sapling")
                    expectVarbit("farming_transmit_l", 8)
                    server("farming clock +900 min (celastrus: 5 stages x 160)") { player ->
                        FarmingClock.skewMinutes += 900
                        FarmingHooks.refresh(player)
                    }
                    expectVarbit("farming_transmit_l", 13)
                    locOp(PATCH_LOC, "Check-health", near = PATCH, radius = 2)
                    idle(4)
                    expectVarbit("farming_transmit_l", 14)
                    locOp(PATCH_LOC, "Harvest", near = PATCH, radius = 2)
                    idle(20)
                    expectCarrying("celastrus_wood", 3)
                    expectVarbit("farming_transmit_l", 17)
                    locOp(PATCH_LOC, "Chop", near = PATCH, radius = 2)
                    idle(4)
                    expectVarbit("farming_transmit_l", 28)
                    locOp(PATCH_LOC, "Clear", near = PATCH, radius = 2)
                    idle(4)
                    expectVarbit("farming_transmit_l", 3)
                }
            )
        } finally {
            FarmingClock.skewMinutes = 0
        }

    private companion object {
        const val PATCH_LOC = "farming_celastrus_patch_1"
        /** Map: the celastrus patch in the Farming Guild's advanced tier. */
        val PATCH = CoordGrid(1243, 3749, 0)
        val STAND = CoordGrid(1241, 3747, 0)
    }
}
