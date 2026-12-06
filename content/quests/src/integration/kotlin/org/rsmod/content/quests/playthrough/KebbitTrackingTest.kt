package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.hunter.Tracking
import org.rsmod.map.CoordGrid

/**
 * Polar kebbit tracking (Wiki "Tracking", "Polar kebbit"), the whole chain: inspect the hole, follow
 * the log to the next node, inspect its tunnel and the tunnel out, then attack the snow drift with
 * a noose wand (Hunter 3: certain catch) for the Wiki's 30 xp and loot. The trail rolls are pinned
 * (0: the first edge in tracking.tsv order).
 */
@Execution(ExecutionMode.SAME_THREAD)
class KebbitTrackingTest {
    private fun GameTestState.run(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(playthrough(COOKS_ASSISTANT, CooksAssistant::class, Tracking::class, block = block))

    @Test
    fun GameTestState.`track and catch a polar kebbit`() = run {
        setLevel("hunter", 3)
        give("noose_wand")
        wear("noose_wand")
        var before = 0
        server("xp before") { before = it.statMap.getFineXP(stats.hunter) }
        // Blue den: the first edge is the hollow log to the red node (found 2 of N_min 3).
        pinRandom(0, 0)
        locOp("hunting_trail_spawn_polar1", "Inspect", near = BLUE_DEN)
        expectVarbit("hunting_trail_state8_7", 3)
        // Red node: its first unused edge is the tunnel (8_6) out at the blue mouth (8_8).
        locOp("hunting_trail_clue8_6", "Inspect", near = RED_TUNNEL)
        expectVarbit("hunting_trail_state8_6", 3)
        locOp("hunting_trail_clue8_8", "Inspect", near = BLUE_TUNNEL)
        expectVarbit("hunting_trail_state8_8", 3)
        // Third node found: the blue snow drift hides the kebbit.
        locOp("hunting_trail_end_polar", "Attack", near = BLUE_DRIFT, radius = 0)
        expectCarrying("huntingbeast_polar_fur")
        expectCarrying("bones")
        expectCarrying("spit_raw_beast_meat")
        expectVarbit("hunting_trail_state8_7", 0)
        server("30 xp") { p -> assertEquals(300, p.statMap.getFineXP(stats.hunter) - before) }
    }

    @Test
    fun GameTestState.`a connector off the trail shows nothing`() = run {
        pinRandom(0, 0)
        locOp("hunting_trail_spawn_polar1", "Inspect", near = BLUE_DEN)
        // The hollow log to green is not the red node's next segment.
        locOp("hunting_trail_clue8_0", "Inspect", near = GREEN_LOG)
        expectVarbit("hunting_trail_state8_0", 0)
    }

    private companion object {
        val BLUE_DEN = CoordGrid(2711, 3830, 1)
        val BLUE_DRIFT = CoordGrid(2712, 3831, 1)
        val BLUE_TUNNEL = CoordGrid(2718, 3832, 1)
        val RED_TUNNEL = CoordGrid(2718, 3829, 1)
        val GREEN_LOG = CoordGrid(2712, 3815, 1)
    }
}
