package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.farming.Farming
import org.rsmod.content.skills.farming.FarmingHooks
import org.rsmod.content.skills.farming.TwistedBush
import org.rsmod.map.CoordGrid

/**
 * Op-coverage C1, map square 4922 (the Farming Guild): ops that were unbound.
 * - Twisted bush (loc 34712) Search: Wiki "Twisted bush", "You don't find anything."
 * - Taylor (npc 8629) "Pay (Celastrus tree)": Wiki "Taylor" protects a celastrus tree for 8 potato
 *   cactus. The generic gardener Pay takes the fee from the planted celastrus patch.
 */
@Execution(ExecutionMode.SAME_THREAD) // the farming refresh shares the farming clock
class FarmingGuildOpsTest {
    @Test
    fun GameTestState.`searching the twisted bush finds nothing`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, TwistedBush::class) {
                placeLoc("twisted_bow_bush", BUSH)
                standAt(BUSH_STAND, teleport = true)
                locOp("twisted_bow_bush", "Search", near = BUSH, radius = 0)
                idle(2)
                expectMessage(TwistedBush.SEARCH_MESSAGE)
            }
        )

    @Test
    fun GameTestState.`taylor protects a planted celastrus tree for 8 potato cactus`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, Farming::class) {
                setLevel("farming", 99)
                give("rake")
                give("spade")
                give("plantpot_celastrus_tree_sapling")
                placeLoc(PATCH_LOC, PATCH)
                standAt(PATCH_STAND, teleport = true)
                server("farming refresh") { player -> FarmingHooks.refresh(player) }
                locOp(PATCH_LOC, "Rake", near = PATCH, radius = 2)
                idle(20)
                useOnLoc("plantpot_celastrus_tree_sapling", PATCH_LOC, near = PATCH, radius = 2)
                idle(5)
                expectNotCarrying("plantpot_celastrus_tree_sapling")
                give("cactus_potato", 8)
                npcOp("farming_gardener_farmguild_celastrus", "Pay (Celastrus tree)", at = TAYLOR)
                expectNotCarrying("cactus_potato")
            }
        )

    private companion object {
        /**
         * The bush is staged on the approach south of the guild door: the Wiki map's 1275,3745 is
         * a marker, not a checked tile. KourendDiaryMediumTest stands at 1248,3722 (walkable).
         */
        val BUSH = CoordGrid(1248, 3720, 0)
        val BUSH_STAND = CoordGrid(1248, 3722, 0)
        const val PATCH_LOC = "farming_celastrus_patch_1"
        /** As CelastrusPatchTest: the celastrus patch in the guild's advanced tier. */
        val PATCH = CoordGrid(1243, 3749, 0)
        val PATCH_STAND = CoordGrid(1241, 3747, 0)
        /** npcs_members_infobox.toml: Taylor's spawn 0_19_58_31_42. */
        val TAYLOR = CoordGrid(1247, 3754, 0)
    }
}
