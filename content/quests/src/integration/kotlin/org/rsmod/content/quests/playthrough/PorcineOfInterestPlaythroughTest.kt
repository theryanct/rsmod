package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.porcine.PorcineOfInterest
import org.rsmod.content.quests.porcine.PorcineOfInterest.Companion.PORCINE
import org.rsmod.map.CoordGrid

/**
 * A Porcine of Interest, one step per OSRS Wiki Quick guide step: the Draynor notice board, Sarah
 * at the South Falador farm, the trail to the strange hole, the skeleton in the Sourhog Cave,
 * Spria's goggles, the Sourhog, its foot, Sarah's bounty and Spria. Loc coords are the Wiki map's.
 * Spria is spawned as the world's `slayer_master_9` multinpc (the quest binds its op1).
 *
 * Not driven: the fight (the Sourhog's kill event is published, `npcKilled`).
 *
 * TODO (runner): climbing the blockage only starts the fight from its north side
 * (`PorcineOfInterest.blockage`, `player.coords.z > loc.coords.z`), and the runner's approach takes
 * the first reachable tile (south first), so the "Climb over the blockage?" prompt can't be driven
 * here; the kill is published straight after entering the cave.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PorcineOfInterestPlaythroughTest {
    /** The whole quest: the foot to Sarah ("Talking to Sarah (2)"), then Spria ("(3)"). */
    @Test
    fun GameTestState.`porcine of interest playthrough`() =
        runPlaythrough(
            playthrough(PORCINE, PorcineOfInterest::class) {
                toFootCut()
                // Quick guide 10: back to Sarah with the foot.
                talk("farming_shopkeeper_1", options = listOf(BOUNTY))
                expectState(PorcineOfInterest.BOUNTY_PAID)
                expectNotCarrying("porcine_sourhog_trophy")
                expectCarrying("coins", 5_000)
                // Quick guide 11: Spria in Draynor Village.
                talk("slayer_master_9")
                expectComplete()
            }
        )

    /** Quick guide 1-9: up to the Sourhog's foot in the backpack. */
    @Test
    fun GameTestState.`porcine of interest to the sourhog foot`() =
        runPlaythrough(playthrough(PORCINE, PorcineOfInterest::class) { toFootCut() })

    /**
     * Interruption: closing Spria's chat at the goggles box (the goggles are already handed over)
     * and talking again still moves the quest on.
     */
    @Test
    fun GameTestState.`porcine of interest close at the goggles then talk again`() =
        runPlaythrough(
            playthrough(PORCINE, PorcineOfInterest::class) {
                toSkeleton()
                talk("slayer_master_9", at = SPRIA, closeAt = CloseAt.Box)
                // At GOGGLES the Wiki menu ("After acquiring the Reinforced goggles") has no exit
                // option, so the re-talk is closed on its first page.
                talkAndClose("slayer_master_9", closeAfter = 1)
                expectState(PorcineOfInterest.GOGGLES)
                expectCarrying("slayer_reinforced_goggles")
            }
        )

    /** Interruption at the bounty hand-in: the foot is kept; talking again pays the bounty. */
    @Test
    fun GameTestState.`porcine of interest close at the bounty hand-in`() =
        runPlaythrough(
            playthrough(PORCINE, PorcineOfInterest::class) {
                toFootCut()
                talk("farming_shopkeeper_1", options = listOf(BOUNTY), closeAt = CloseAt.Box)
                talk("farming_shopkeeper_1", options = listOf(BOUNTY))
                expectState(PorcineOfInterest.BOUNTY_PAID)
                expectNotCarrying("porcine_sourhog_trophy")
                expectCarrying("coins", 5_000)
            }
        )

    /** Quick guide 1-6: the notice board, Sarah, the trail, the hole and the skeleton. */
    private fun PlaythroughBuilder.toSkeleton() {
        // Quick guide 1: the notice board behind Draynor's wine stall.
        locOp(
            "porcine_noticeboard",
            "Check",
            near = NOTICEBOARD,
            radius = 3,
            options = listOf("Yes."),
            expectDialogue = true,
        )
        expectState(PorcineOfInterest.BOARD)
        // Quick guide 2: Sarah at the South Falador farm.
        talk(
            "farming_shopkeeper_1",
            at = SARAH,
            options = listOf(BOUNTY, "I think that'll be all for now."),
        )
        expectState(PorcineOfInterest.SARAH)
        // Quick guide 3-4: the crossroads north of Draynor; the cart points north-east.
        locOp(
            "porcine_tracking_cart_visible",
            "Investigate",
            near = CART,
            radius = 4,
            expectDialogue = true,
        )
        expectState(PorcineOfInterest.SARAH)
        // Quick guide 5: a rope on the strange hole, then climb down.
        give("rope")
        useOnLoc("rope", "porcine_hole_norope", near = HOLE, radius = 4, expectDialogue = true)
        expectState(PorcineOfInterest.HOLE)
        expectNotCarrying("rope")
        locOp("porcine_hole_rope", "Climb-down", near = HOLE, radius = 4)
        expectNear(CAVE_START)
        // Quick guide 6: the skeleton at the far end; the Sourhog knocks you out.
        locOp(
            "porcine_skeleton_visible_op",
            "Investigate",
            near = SKELETON,
            radius = 4,
            expectDialogue = true,
        )
        expectState(PorcineOfInterest.ATTACKED)
        expectNear(SPRIA, radius = 4)
    }

    /** Quick guide 1-9: through Spria's goggles, the Sourhog and its foot. */
    private fun PlaythroughBuilder.toFootCut() {
        toSkeleton()
        // Quick guide 7: Spria's reinforced goggles.
        // Six options: the exit is on the second page.
        talk("slayer_master_9", at = SPRIA, options = listOf(MORE, THATS_ALL))
        expectState(PorcineOfInterest.GOGGLES)
        expectCarrying("slayer_reinforced_goggles")
        // Quick guide 8: goggles on, back down the hole, the Sourhog (see the class TODO).
        wear("slayer_reinforced_goggles")
        expectNotCarrying("slayer_reinforced_goggles")
        locOp("porcine_hole_rope", "Climb-down", near = HOLE, radius = 4)
        expectNear(CAVE_START)
        npcKilled("porcine_sourhog_second", at = HOG)
        expectState(PorcineOfInterest.KILLED)
        // Quick guide 9: a knife takes the foot off the carcass.
        give("knife")
        locOp(
            "porcine_dead_sourhog_withfoot",
            "Cut-foot",
            near = HOG,
            radius = 3,
            expectDialogue = true,
        )
        expectCarrying("porcine_sourhog_trophy")
        expectState(PorcineOfInterest.KILLED)
    }

    private companion object {
        const val BOUNTY = "Talk about the bounty."
        const val THATS_ALL = "That'll be all for now."
        const val MORE = "More..."
        val SARAH = coords("0_47_51_28_30")
        val SPRIA = coords("0_48_51_19_3")
        /** Noticeboard (Draynor Village), Wiki map. */
        val NOTICEBOARD = CoordGrid(3086, 3251, 0)
        /** Damaged cart, Wiki map. */
        val CART = CoordGrid(3120, 3300, 0)
        /** The Sourhog Cave entrance, Wiki map. */
        val HOLE = CoordGrid(3150, 3347, 0)
        /** Where the rope lands (`PorcineOfInterest.CAVE_START`). */
        val CAVE_START = CoordGrid(3157, 9712, 0)
        /** Skeleton (A Porcine of Interest), Wiki map. */
        val SKELETON = CoordGrid(3163, 9676, 0)
        /** `PorcineOfInterest.HOG_SPAWN`: the carcass is left where the hog dies. */
        val HOG = CoordGrid(3165, 9680, 0)
    }
}
