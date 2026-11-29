package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.elementalworkshop1.ElementalWorkshopI
import org.rsmod.content.quests.elementalworkshop1.ElementalWorkshopI.Companion.ELEMENTAL_WORKSHOP_I
import org.rsmod.map.CoordGrid

/**
 * Elemental Workshop I, one step per OSRS Wiki Quick guide step: the battered book in Seers'
 * Village, its key, the odd looking wall, the water wheel, the bellows, the lava-lit furnace, an
 * elemental rock's ore and the elemental shield at the workbench. Loc coords are the Wiki map's
 * where it has one (bookcase, wall, crates, boxes, workbench, water wheel); the furnace, troughs
 * and bellows have no Wiki map, so their `near` is the room's centre with a wide radius.
 *
 * The quest has no hand-in npc (the shield is made at a bench), so there is no close-at-hand-in
 * test; the requirement test is the 20 Smithing furnace check.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ElementalWorkshopIPlaythroughTest {
    @Test
    fun GameTestState.`elemental workshop i playthrough`() =
        runPlaythrough(
            playthrough(ELEMENTAL_WORKSHOP_I, ElementalWorkshopI::class) {
                // Requirements: 20 Mining, 20 Smithing, 20 Crafting.
                setLevel("mining", 20)
                setLevel("smithing", 20)
                setLevel("crafting", 20)
                toWorkshop()
                machinery()
                elementalOre()
                // Finishing up 3: the ore and four coal in the lit furnace.
                give("coal", 4)
                useOnLoc(
                    "elemental_workshop_ore",
                    "elemental_workshop_furnace_lit",
                    FURNACE,
                    radius = 16,
                )
                expectCarrying("elemental_workshop_bar")
                expectNotCarrying("elemental_workshop_ore")
                expectNotCarrying("coal")
                // Finishing up 4: the metal on the workbench, with a hammer and the slashed book.
                give("hammer")
                useOnLoc(
                    "elemental_workshop_bar",
                    "elemental_workshop_workbench",
                    WORKBENCH,
                    radius = 4,
                )
                expectComplete()
                expectCarrying("elemental_shield")
                expectNotCarrying("elemental_workshop_bar")
            }
        )

    /** Below 20 Smithing the furnace turns the ore away; at 20 it smelts it. */
    @Test
    fun GameTestState.`elemental workshop i needs 20 smithing to smelt`() =
        runPlaythrough(
            playthrough(ELEMENTAL_WORKSHOP_I, ElementalWorkshopI::class) {
                setLevel("mining", 20)
                setLevel("crafting", 20)
                setLevel("smithing", 19)
                toWorkshop()
                machinery()
                elementalOre()
                give("coal", 4)
                useOnLoc(
                    "elemental_workshop_ore",
                    "elemental_workshop_furnace_lit",
                    FURNACE,
                    radius = 16,
                )
                expectNotCarrying("elemental_workshop_bar")
                expectCarrying("elemental_workshop_ore")
                expectCarrying("coal", 4)
                setLevel("smithing", 20)
                useOnLoc(
                    "elemental_workshop_ore",
                    "elemental_workshop_furnace_lit",
                    FURNACE,
                    radius = 16,
                )
                expectCarrying("elemental_workshop_bar")
                expectState(ElementalWorkshopI.STARTED)
            }
        )

    /** Getting started: the book, its key, the odd looking wall and the stairs down. */
    private fun PlaythroughBuilder.toWorkshop() {
        // Getting started 1-2: the bookcase in the house south of the anvil.
        locOp("elemental_workshop_bookcase", "Search", near = BOOKCASE, radius = 3)
        expectCarrying("elemental_workshop_shield_book")
        // Getting started 3: read it (the low-combat warning box, then the start menu).
        heldOp(
            "elemental_workshop_shield_book",
            "Read",
            options = listOf("Yes."),
            expectDialogue = true,
        )
        expectState(ElementalWorkshopI.STARTED)
        expectVarbit("elemental_workshop_book", 1)
        // A knife on the book: the battered key, the book becomes the slashed book.
        give("knife")
        useOnHeld("knife", "elemental_workshop_shield_book")
        expectCarrying("elemental_workshop_key")
        expectCarrying("elemental_workshop_shield_book_slashed")
        expectNotCarrying("elemental_workshop_shield_book")
        // Getting started 4: the key on the odd looking wall in the anvil house, from the south
        // (ElementalWorkshopI.unlockWall picks the far side by the player's z).
        standAt(OUTSIDE_WALL)
        useOnLoc("elemental_workshop_key", "elemental_workshop_oddwall_l", near = WALL, radius = 3)
        expectNear(INSIDE_WALL)
        // Getting started 5: down the stairs.
        locOp("elemental_workshop_spiralstairstop", "Climb-down", near = STAIRS_TOP, radius = 6)
        expectVarbit("elemental_workshop_stairs", 1)
    }

    /** Repairing the Workshop: the water wheel, the bellows and the furnace lit with lava. */
    private fun PlaythroughBuilder.machinery() {
        // Repairing 2-4: the east water controls, then the west ones, then the lever.
        locOp("elemental_workshop_valve_1_red", "Turn", near = EAST_VALVES, radius = 6)
        expectVarbit("elemental_workshop_gate2", 1)
        locOp("elemental_workshop_valve_1_red", "Turn", near = WEST_VALVES, radius = 6)
        expectVarbit("elemental_workshop_gate1", 1)
        locOp("elemental_workshop_water_lever", "Pull", near = WATER_WHEEL, radius = 10)
        expectVarbit("elemental_workshop_switch", 1)
        // Repairing 6-7: the leather crate north of the stairs, the needle crates in the west room.
        locOp("elemental_workshop_box_7", "Search", near = LEATHER_CRATE, radius = 3)
        expectCarrying("leather")
        locOp("elemental_workshop_box_2", "Search", near = NEEDLE_CRATES, radius = 3)
        expectCarrying("needle")
        // Repairing 8-10: fix the bellows in the east room and pull their lever.
        give("thread")
        locOp("elemental_workshop_bellows_noanim", "Fix", near = BELLOWS, radius = 16)
        expectVarbit("elemental_workshop_bellows", 1)
        expectNotCarrying("leather")
        locOp("elemental_workshop_air_lever", "Pull", near = BELLOWS, radius = 16)
        expectVarbit("elemental_workshop_bellows_switch", 1)
        // Repairing 11: the stone bowl from the boxes north-east of the middle room.
        locOp("elemental_workshop_box_4", "Search", near = BOWL_BOXES, radius = 3)
        expectCarrying("elemental_workshop_lava_bowl")
        // Repairing 12-14: lava from the trough in the south room, into the furnace.
        // TODO: the trough is five locs (trough_1..5, no Wiki map); trough_1 is assumed reachable.
        useOnLoc(
            "elemental_workshop_lava_bowl",
            "elemental_workshop_trough_1",
            FURNACE,
            radius = 16,
        )
        expectCarrying("elemental_workshop_lava_bowl_full")
        useOnLoc(
            "elemental_workshop_lava_bowl_full",
            "elemental_workshop_furnace_out",
            FURNACE,
            radius = 16,
        )
        expectVarbit("elemental_workshop_fire", 1)
        expectCarrying("elemental_workshop_lava_bowl")
    }

    /** Finishing up 1-2: an elemental rock wakes as an earth elemental that drops the ore. */
    private fun PlaythroughBuilder.elementalOre() {
        give("bronze_pickaxe")
        npcOp(
            "elem1_qip_earth_elemental_rock_version_rock",
            "Mine",
            at = ROCK,
            expectDialogue = false,
        )
        // The fight isn't under test: the elemental's kill event drops the ore where it stood.
        npcKilled("elem1_qip_earth_elemental_rock_version", at = ROCK)
        pickUp("elemental_workshop_ore", near = ROCK, radius = 3)
        expectCarrying("elemental_workshop_ore")
    }

    private companion object {
        /** The bookcase on the east wall of the house south of the anvil (Wiki map). */
        val BOOKCASE = CoordGrid(2716, 3481, 0)
        /** The odd looking wall in the anvil house (code: 2709-2710, 3495; Wiki pin 2710,3496). */
        val WALL = CoordGrid(2710, 3495, 0)
        val OUTSIDE_WALL = CoordGrid(2710, 3494, 0)
        val INSIDE_WALL = CoordGrid(2709, 3496, 0)
        val STAIRS_TOP = CoordGrid(2711, 3498, 0)
        /** The water wheel (Wiki map); the controls are at x 2726 (east) and 2713 (west). */
        val WATER_WHEEL = CoordGrid(2720, 9906, 0)
        val EAST_VALVES = CoordGrid(2726, 9906, 0)
        val WEST_VALVES = CoordGrid(2713, 9906, 0)
        /** The map's elemental_workshop_box_7 (the runner's nearest real one). */
        val LEATHER_CRATE = CoordGrid(2713, 9898, 0)
        /** Wiki: the two stacked crates (id 3395, elemental_workshop_box_2). */
        val NEEDLE_CRATES = CoordGrid(2700, 9887, 0)
        val BOWL_BOXES = CoordGrid(2724, 9894, 0)
        val WORKBENCH = CoordGrid(2717, 9887, 0)
        /** No Wiki map: the east (bellows) and south (furnace, lava) rooms' estimated centres. */
        val BELLOWS = CoordGrid(2740, 9888, 0)
        val FURNACE = CoordGrid(2720, 9872, 0)
        /** An elemental rock in the west cavern (quest npcs.toml, Wiki map x:2690,y:9880). */
        val ROCK = coords("0_42_154_2_24")
    }
}
