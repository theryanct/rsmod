package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.clientofkourend.ClientOfKourend.Companion.CLIENT_OF_KOUREND
import org.rsmod.content.quests.forsakentower.ForsakenTower
import org.rsmod.content.quests.forsakentower.ForsakenTowerPuzzles
import org.rsmod.content.quests.forsakentower.TftGrid
import org.rsmod.content.quests.forsakentower.ForsakenTower.Companion.THE_FORSAKEN_TOWER
import org.rsmod.map.CoordGrid

/**
 * The Forsaken Tower, one step per OSRS Wiki Quick guide step, through the real npc, loc, held and
 * interface ops: the Assembly start, Undor (sent to Ignisia first), the tower's four puzzles (the
 * crank and generator, the power grid's tiles clicked through the interface, the jug pouring and
 * furnace, the fluid table and refinery, the Tower of Hanoi pylons), the hammer used on Undor and
 * the reward from Lady Vulcana.
 *
 * Setup past random rolls only: the grid's shuffle is replaced by a known layout (each tile one
 * Rotate-right short of the picture, one tile one Rotate-left short) and the cleansing fluid's
 * table position is pinned to 3 (tft_progress bits 7-9; bit 15 keeps Ignisia met).
 * Interruptions: the start and the hammer hand-in are first closed part-way.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ForsakenTowerPlaythroughTest {
    @Test
    fun GameTestState.`the forsaken tower playthrough`() =
        runPlaythrough(
            playthrough(THE_FORSAKEN_TOWER, ForsakenTower::class, ForsakenTowerPuzzles::class) {
                completeOtherQuest(CLIENT_OF_KOUREND)

                // Start: Lady Vulcana Lovakengj in the Lovakengj Assembly (closed once first).
                talkAndClose("vulcana_lovakengj", closeAfter = 2, at = VULCANA)
                expectState(0)
                talk("vulcana_lovakengj", options = listOf("I'm looking for a quest.", "I'll get going."))
                expectState(2)

                // Undor sends the player to Ignisia first.
                talk("wint_master_smith", at = UNDOR)
                expectState(2)
                talk("wint_master_pyromancer", at = IGNISIA, options = listOf("I'm fine thanks."))
                talk("wint_master_smith", options = listOf("I've been sent to help you."))
                expectState(3)

                // The display case.
                locOp("lovaquest_tower_display_case", "Inspect", near = CASE)
                // QH 4: in the tower, no lock green yet.
                expectState(4)

                // The Powerless Grid.
                locOp("lovaquest_tower_crate_crank", "Search", near = CRANK_CRATE)
                expectCarrying("lovaquest_crank")
                locOp("lovaquest_tower_generator", "Inspect", near = GENERATOR, options = listOf("Start the generator."))
                expectVarbit("lovaquest_electricity", 2)
                expectNotCarrying("lovaquest_crank")
                locOp("lovaquest_power_grid", "Inspect", near = GRID, options = listOf("Yes."))
                expectVarbit("lovaquest_electricity", 3)
                for (slot in 0 until TftGrid.SIZE) {
                    val turns = if (slot == LEFT_SLOT) 3 else 1
                    setVarbit(gridVarbit(slot), (TftGrid.target(slot) + 4 - turns) % 4)
                }
                for (slot in 0 until TftGrid.SIZE) {
                    if (slot != LEFT_SLOT) ifButton("lovaquest_electricity:grid", sub = slot, op = 1)
                }
                ifButton("lovaquest_electricity:grid", sub = LEFT_SLOT, op = 2)
                expectVarbit("lovaquest_electricity", 4)
                // QH 5-7: one per lock.
                expectState(5)

                // The Forsaken Furnace: 4 gallons with a 5- and an 8-gallon jug.
                locOp("lovaquest_tower_shelves_jugs", "Search", near = JUGS, options = listOf("Take both."))
                expectCarrying("lovaquest_jug_small")
                expectCarrying("lovaquest_jug_large")
                locOp("lovaquest_tower_shelves_tinderbox", "Search", near = TINDERBOX)
                expectCarrying("tinderbox")
                fill() // 5-0
                useOnHeld("lovaquest_jug_small", "lovaquest_jug_large") // 0-5
                fill() // 5-5
                useOnHeld("lovaquest_jug_small", "lovaquest_jug_large") // 2-8
                heldOp("lovaquest_jug_large", "Check", options = listOf("Empty the jug.")) // 2-0
                useOnHeld("lovaquest_jug_small", "lovaquest_jug_large") // 0-2
                fill() // 5-2
                useOnHeld("lovaquest_jug_small", "lovaquest_jug_large") // 0-7
                fill() // 5-7
                useOnHeld("lovaquest_jug_small", "lovaquest_jug_large") // 4-8
                useOnLoc("lovaquest_jug_small", "lovaquest_tower_coolant_furnace", near = COOLANT_FURNACE)
                expectVarbit("lovaquest_furnace", 3)
                locOp("lovaquest_tower_furnace", "Light", near = FURNACE)
                expectVarbit("lovaquest_furnace", 4)
                expectState(6)

                // The Pernicious Potions.
                locOp("lovaquest_tower_shelves_notes", "Search", near = NOTES)
                expectCarrying("lovaquest_fluid_note")
                heldOp("lovaquest_fluid_note", "Read")
                setVarp("tft_progress", (CLEANSING_POSITION shl 7) or (1 shl 15))
                locOp("lovaquest_tower_fluid_table", "Take-from", near = TABLE, options = listOf("Unknown fluid 3"))
                expectCarrying("lovaquest_cleansing_fluid_3")
                useOnLoc(
                    "lovaquest_cleansing_fluid_3",
                    "lovaquest_tower_refinery",
                    near = REFINERY,
                    options = listOf("Yes.", "Yes."),
                )
                expectVarbit("lovaquest_refinery", 3)
                locOp("lovaquest_tower_refinery", "Activate", near = REFINERY)
                expectVarbit("lovaquest_refinery", 4)

                // The Pylons: the Wiki's 15 moves, west to centre.
                locOp("lovaquest_tower_altar", "Inspect", near = ALTAR)
                for ((from, to) in HANOI) {
                    locOp("lovaquest_pylon_${from + 1}", "Rebalance", near = PYLONS[from], radius = 1)
                    locOp("lovaquest_pylon_${to + 1}", "Rebalance", near = PYLONS[to], radius = 1)
                }
                expectVarbit("lovaquest_altar", 2)
                expectState(8)

                // Dinh's hammer.
                locOp("lovaquest_tower_display_case", "Search", near = CASE)
                expectState(9)
                expectCarrying("lovaquest_hammer")

                // Finishing up: the hammer used on Undor, then Lady Vulcana.
                useOnNpc("lovaquest_hammer", "wint_master_smith", options = listOf("Yes."), at = UNDOR)
                expectState(10)
                expectNotCarrying("lovaquest_hammer")
                talk("vulcana_lovakengj", at = VULCANA)
                expectComplete()
                expectCarrying("veos_memoirs_lova_page")
                expectCarrying("coins", 6_000)
            }
        )

    private fun PlaythroughBuilder.fill() {
        useOnLoc("lovaquest_jug_small", "lovaquest_tower_coolant", near = COOLANT)
    }

    private companion object {
        val VULCANA = CoordGrid(1483, 3748, 0)
        val UNDOR = CoordGrid(1625, 3942, 0)
        val IGNISIA = CoordGrid(1634, 3949, 0)
        val CASE = CoordGrid(1381, 3820, 0)
        val CRANK_CRATE = CoordGrid(1387, 10228, 0)
        val GENERATOR = CoordGrid(1381, 10218, 0)
        val GRID = CoordGrid(1381, 10224, 0)
        val JUGS = CoordGrid(1378, 3826, 0)
        val TINDERBOX = CoordGrid(1381, 3829, 0)
        val COOLANT = CoordGrid(1377, 3828, 0)
        val COOLANT_FURNACE = CoordGrid(1383, 3829, 0)
        val FURNACE = CoordGrid(1384, 3828, 0)
        val NOTES = CoordGrid(1387, 3820, 1)
        val TABLE = CoordGrid(1381, 3826, 1)
        val REFINERY = CoordGrid(1381, 3819, 1)
        val ALTAR = CoordGrid(1381, 3821, 2)
        val PYLONS = listOf(CoordGrid(1380, 3824, 2), CoordGrid(1382, 3824, 2), CoordGrid(1384, 3824, 2))

        const val LEFT_SLOT = 7
        const val CLEANSING_POSITION = 3

        /** Wiki: W-E, W-C, E-C, W-E, C-W, C-E, W-E, W-C, E-C, E-W, C-W, E-C, W-E, W-C, E-C. */
        val HANOI =
            listOf(0 to 2, 0 to 1, 2 to 1, 0 to 2, 1 to 0, 1 to 2, 0 to 2, 0 to 1, 2 to 1, 2 to 0, 1 to 0, 2 to 1, 0 to 2, 0 to 1, 2 to 1)

        fun gridVarbit(slot: Int): String = "lovaquest_power_grid_${'a' + slot / 6}${slot % 6 + 1}"
    }
}
