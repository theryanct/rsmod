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
 * Kebbit tracking through the real map's placements. Common kebbit, razor-backed kebbit and feldip
 * weasel: inspect the burrow, each node's plant, then attack the end bush (Hunter at the creature's
 * level; their catch chance is unsourced: no roll). Each walk pins the path picks made when the den
 * is inspected (0: the first unused edge in tracking.tsv order, as Tracking.walk picks them).
 *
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
        // Third node found: the blue snow drift hides the kebbit (the line names the cache's "Snow drift").
        locOp("hunting_trail_end_polar", "Search", near = BLUE_DRIFT, radius = 0)
        expectMessage("Something is hiding in the snow drift.")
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

    /**
     * Common kebbit (Piscatoris, tracking.tsv's cache-read graph): the NE burrow's first edge in file
     * order runs to the bush node at 2343,3568; from there to 2337,3565, back to the S den and on to
     * the bush at 2323,3563 (5 nodes = N_min, a hiding spot: the end). Four picks, all pinned 0. The
     * plant whose type has a placement at each end (clue3_3) shows nothing at the far node's one.
     */
    @Test
    fun GameTestState.`track and catch a common kebbit`() = run {
        setLevel("hunter", 3)
        give("noose_wand")
        wear("noose_wand")
        var before = 0
        server("xp before") { before = it.statMap.getFineXP(stats.hunter) }
        pinRandom(0, 0, 0, 0)
        locOp("hunting_trail_spawn6", "Inspect", near = CoordGrid(2341, 3577, 0), radius = 0)
        expectVarbit("hunting_trail_state3_8", 3)
        // At the 2343,3568 bush node: clue3_3's placement by the 2337,3565 node is not this node's.
        locOp("hunting_trail_clue3_3", "Inspect", near = CoordGrid(2338, 3563, 0), radius = 0)
        expectMessage("You find nothing of interest.")
        locOp("hunting_trail_clue3_3", "Inspect", near = CoordGrid(2346, 3566, 0), radius = 0)
        expectVarbit("hunting_trail_state3_3", 3)
        locOp("hunting_trail_clue3_2", "Inspect", near = CoordGrid(2335, 3561, 0), radius = 0)
        expectVarbit("hunting_trail_state3_2", 3)
        locOp("hunting_trail_clue3_0", "Inspect", near = CoordGrid(2330, 3562, 0), radius = 0)
        expectVarbit("hunting_trail_state3_0", 3)
        locOp("hunting_trail_end_bush35_55", "Search", near = COMMON_END, radius = 0)
        expectMessage("Something is hiding in the bush.")
        locOp("hunting_trail_end_bush35_55", "Attack", near = COMMON_END, radius = 0)
        expectCarrying("huntingbeast_woodland_fur")
        expectCarrying("bones")
        expectCarrying("spit_raw_beast_meat")
        expectVarbit("hunting_trail_state3_8", 0)
        server("36 xp") { p -> assertEquals(360, p.statMap.getFineXP(stats.hunter) - before) }
    }

    /**
     * Wiki "Noose wand": "without the noose wand, a Kebbit will simply be scared off". The common
     * kebbit walk above, but the wand is only carried at the end bush: Attack loses the trail (its
     * footprints are cleared), and a wielded Attack after it finds nothing and catches nothing.
     */
    @Test
    fun GameTestState.`attacking without a noose wand scares the kebbit off`() = run {
        setLevel("hunter", 3)
        give("noose_wand")
        pinRandom(0, 0, 0, 0)
        locOp("hunting_trail_spawn6", "Inspect", near = CoordGrid(2341, 3577, 0), radius = 0)
        expectVarbit("hunting_trail_state3_8", 3)
        locOp("hunting_trail_clue3_3", "Inspect", near = CoordGrid(2346, 3566, 0), radius = 0)
        expectVarbit("hunting_trail_state3_3", 3)
        locOp("hunting_trail_clue3_2", "Inspect", near = CoordGrid(2335, 3561, 0), radius = 0)
        expectVarbit("hunting_trail_state3_2", 3)
        locOp("hunting_trail_clue3_0", "Inspect", near = CoordGrid(2330, 3562, 0), radius = 0)
        expectVarbit("hunting_trail_state3_0", 3)
        locOp("hunting_trail_end_bush35_55", "Attack", near = COMMON_END, radius = 0)
        expectMessage("You need to be wielding a noose wand to catch this creature.")
        expectVarbit("hunting_trail_state3_8", 0)
        expectVarbit("hunting_trail_state3_0", 0)
        wear("noose_wand")
        locOp("hunting_trail_end_bush35_55", "Attack", near = COMMON_END, radius = 0)
        expectMessage("There's nothing hiding here.")
        expectNotCarrying("huntingbeast_woodland_fur")
    }

    /**
     * Razor-backed kebbit (Piscatoris): the den at 2360,3611 runs to the bush at 2360,3602, the den at
     * 2353,3595, the bush at 2355,3601 and back to the 2360,3602 bush (5th node, a hiding spot).
     */
    @Test
    fun GameTestState.`track and catch a razor-backed kebbit`() = run {
        setLevel("hunter", 49)
        give("noose_wand")
        wear("noose_wand")
        var before = 0
        server("xp before") { before = it.statMap.getFineXP(stats.hunter) }
        pinRandom(0, 0, 0, 0)
        locOp("hunting_trail_spawn3", "Inspect", near = CoordGrid(2360, 3611, 0), radius = 0)
        expectVarbit("hunting_trail_state1_6", 3)
        locOp("hunting_trail_clue1_0", "Inspect", near = CoordGrid(2362, 3598, 0), radius = 0)
        expectVarbit("hunting_trail_state1_0", 3)
        locOp("hunting_trail_clue1_1", "Inspect", near = CoordGrid(2355, 3598, 0), radius = 0)
        expectVarbit("hunting_trail_state1_1", 3)
        locOp("hunting_trail_clue1_3", "Inspect", near = CoordGrid(2358, 3599, 0), radius = 0)
        expectVarbit("hunting_trail_state1_3", 3)
        locOp("hunting_trail_end_bush29", "Attack", near = CoordGrid(2360, 3602, 0), radius = 0)
        expectCarrying("huntingbeast_bigspike")
        expectCarrying("bones")
        expectCarrying("spit_raw_beast_meat")
        server("348.5 xp") { p -> assertEquals(3485, p.statMap.getFineXP(stats.hunter) - before) }
    }

    /**
     * Feldip weasel: the east burrow runs to the bush at 2542,2881, through the junction at 2533,2880
     * (a node with no loc) to the bush at 2525,2882, the west den, and back to the 2525,2882 bush.
     * Five picks: at the 2525,2882 bush the first edge (6_3 to the west den) leaves 6_4 to finish.
     */
    @Test
    fun GameTestState.`track and catch a feldip weasel`() = run {
        setLevel("hunter", 7)
        give("noose_wand")
        wear("noose_wand")
        var before = 0
        server("xp before") { before = it.statMap.getFineXP(stats.hunter) }
        pinRandom(0, 0, 0, 0, 0)
        locOp("hunting_trail_spawn_jungle1", "Inspect", near = CoordGrid(2554, 2882, 0), radius = 0)
        expectVarbit("hunting_trail_state7_6", 3)
        locOp("hunting_trail_clue7_2", "Inspect", near = CoordGrid(2537, 2880, 0), radius = 0)
        expectVarbit("hunting_trail_state7_2", 3)
        locOp("hunting_trail_clue6_7", "Inspect", near = CoordGrid(2531, 2881, 0), radius = 0)
        expectVarbit("hunting_trail_state6_7", 3)
        locOp("hunting_trail_clue6_3", "Inspect", near = CoordGrid(2522, 2881, 0), radius = 0)
        expectVarbit("hunting_trail_state6_3", 3)
        locOp("hunting_trail_clue6_4", "Inspect", near = CoordGrid(2524, 2886, 0), radius = 0)
        expectVarbit("hunting_trail_state6_4", 3)
        locOp("hunting_trail_end_jungle", "Attack", near = CoordGrid(2525, 2882, 0), radius = 0)
        expectCarrying("huntingbeast_jungle_fur")
        expectCarrying("bones")
        expectCarrying("spit_raw_beast_meat")
        server("48 xp") { p -> assertEquals(480, p.statMap.getFineXP(stats.hunter) - before) }
    }

    private companion object {
        val COMMON_END = CoordGrid(2323, 3563, 0)
        val BLUE_DEN = CoordGrid(2711, 3830, 1)
        val BLUE_DRIFT = CoordGrid(2712, 3831, 1)
        val BLUE_TUNNEL = CoordGrid(2718, 3832, 1)
        val RED_TUNNEL = CoordGrid(2718, 3829, 1)
        val GREEN_LOG = CoordGrid(2712, 3815, 1)
    }
}
