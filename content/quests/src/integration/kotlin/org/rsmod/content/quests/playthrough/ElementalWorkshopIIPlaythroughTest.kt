package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.elementalworkshop1.ElementalWorkshopI
import org.rsmod.content.quests.elementalworkshop1.ElementalWorkshopI.Companion.ELEMENTAL_WORKSHOP_I
import org.rsmod.content.quests.elementalworkshop2.ElementalWorkshopII
import org.rsmod.content.quests.elementalworkshop2.ElementalWorkshopII.Companion.ELEMENTAL_WORKSHOP_II
import org.rsmod.map.CoordGrid

/**
 * Elemental Workshop II, one step per OSRS Wiki Quick guide step: the Exam Centre bookcase, the
 * key in EW1's water room machinery, the hatch, the schematics, the claw (EW1 workbench), the
 * junction box, pipe and cogs, the crane / press / water tank / fan run, the extractor gun and the
 * mind helmet. Elemental Workshop I (a requirement) is set complete, not played; the two elemental
 * bars are smelted in its workshop (machinery started, ore from two elemental rocks).
 *
 * The close tests shut the one-box dialogue at each hand-in a25e5b10 reordered (the claw on the
 * crane, the primed bar off the cart, the mind bar out of the gun, the workbench completion) and
 * play on: nothing may be lost and the quest must still finish.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ElementalWorkshopIIPlaythroughTest {
    /**
     * Bug (reach, not the script): "I can't reach that!" at two repairs, so the quest can't be
     * finished. The broken piping (elemental_piping_blue_broken_multi, 1953,5168,3, shape 10
     * angle 3; bound at ElementalWorkshopII.kt:102) has one walkable tile next to it on the
     * catwalk (1953,5167) and the reach check refuses it. The low fan pin
     * (elem2_wind_pin_low_multi, 1959,5157,2, shape 4 angle 2; ElementalWorkshopII.kt:110) passes
     * the reach check from none of its 6 walkable neighbours, while the high pin on the same tile
     * works. The close tests below stand in for those two repairs with their varbits.
     */
    // Was @Disabled for the reach bug; fixed by world (fix/ui-ew2-reach-by-world: onApLocT across
    // the catwalk rail).
    @Test
    fun GameTestState.`elemental workshop ii playthrough`() =
        runPlaythrough(playthrough(ELEMENTAL_WORKSHOP_II, *SCRIPTS) { quest(close = null) })

    @Test
    fun GameTestState.`elemental workshop ii close at the claw then continue`() =
        runPlaythrough(playthrough(ELEMENTAL_WORKSHOP_II, *SCRIPTS) { quest(Close.CLAW) })

    @Test
    fun GameTestState.`elemental workshop ii close at the primed bar then continue`() =
        runPlaythrough(playthrough(ELEMENTAL_WORKSHOP_II, *SCRIPTS) { quest(Close.PRIMED_BAR) })

    @Test
    fun GameTestState.`elemental workshop ii close at the mind bar then continue`() =
        runPlaythrough(playthrough(ELEMENTAL_WORKSHOP_II, *SCRIPTS) { quest(Close.MIND_BAR) })

    @Test
    fun GameTestState.`elemental workshop ii close at the workbench completion`() =
        runPlaythrough(playthrough(ELEMENTAL_WORKSHOP_II, *SCRIPTS) { quest(Close.WORKBENCH) })

    /** The scroll lost before it's read: the bookcase has it again, with the book or without. */
    @Test
    fun GameTestState.`elemental workshop ii lost scroll is in the bookcase`() =
        runPlaythrough(
            playthrough(ELEMENTAL_WORKSHOP_II, *SCRIPTS) {
                forceState(ElementalWorkshopII.BOOK_READ)
                give("elemental_workshop_helm_book")
                locOp("elemental_workshop_2_bookcase", "Search", near = BOOKCASE, radius = 3)
                expectCarrying("elemental_workshop_2_note", 1)
                expectCarrying("elemental_workshop_helm_book", 1)
                // With both in the backpack there's nothing more.
                locOp("elemental_workshop_2_bookcase", "Search", near = BOOKCASE, radius = 3)
                expectCarrying("elemental_workshop_2_note", 1)
                expectCarrying("elemental_workshop_helm_book", 1)
                heldOp("elemental_workshop_2_note", READ, expectDialogue = true)
                expectState(ElementalWorkshopII.SCROLL_READ)
                locOp("elemental_workshop_2_boiler_for_key", "Search", near = MACHINERY, radius = 3, expectDialogue = true)
                expectCarrying("elemental_workshop_2_key")
            }
        )

    /** Once it's read the scroll has done its work: the bookcase gives no more of them. */
    @Test
    fun GameTestState.`elemental workshop ii read scroll stays gone`() =
        runPlaythrough(
            playthrough(ELEMENTAL_WORKSHOP_II, *SCRIPTS) {
                forceState(ElementalWorkshopII.SCROLL_READ)
                setVarbit("elemental_quest_2_hide_key", 1)
                locOp("elemental_workshop_2_bookcase", "Search", near = BOOKCASE, radius = 3)
                expectCarrying("elemental_workshop_helm_book", 1)
                expectNotCarrying("elemental_workshop_2_note")
            }
        )

    private enum class Close {
        CLAW,
        PRIMED_BAR,
        MIND_BAR,
        WORKBENCH,
    }

    private fun PlaythroughBuilder.quest(close: Close?) {
        startingOut()
        theKey()
        theCrane(close)
        // The close tests skip the unreachable piping (see the playthrough's @Disabled).
        repairs(reachBugs = close == null)
        operateTheMachine()
        finishingUp(close)
    }

    /** Quick guide "Starting out": the requirements, the beaten book and the scroll. */
    private fun PlaythroughBuilder.startingOut() {
        completeOtherQuest(ELEMENTAL_WORKSHOP_I)
        setLevel("smithing", 30)
        setLevel("magic", 20)
        locOp(
            "elemental_workshop_2_bookcase",
            "Search",
            near = BOOKCASE,
            radius = 3,
            options = listOf("Yes."),
            expectDialogue = true,
        )
        expectState(ElementalWorkshopII.STARTED)
        expectCarrying("elemental_workshop_helm_book")
        expectCarrying("elemental_workshop_2_note")
        heldOp("elemental_workshop_helm_book", READ, expectDialogue = true)
        heldOp("elemental_workshop_2_note", READ, expectDialogue = true)
        expectVarbit("elemental_quest_2_hide_key", 1)
        expectState(ElementalWorkshopII.SCROLL_READ) // Quest Helper 3: get the key
    }

    /** Quick guide "The second key": the water room machinery, then the hatch. */
    private fun PlaythroughBuilder.theKey() {
        locOp(
            "elemental_workshop_2_boiler_for_key",
            "Search",
            near = MACHINERY,
            radius = 3,
            expectDialogue = true,
        )
        expectState(ElementalWorkshopII.KEY)
        expectCarrying("elemental_workshop_2_key")
        useOnLoc(
            "elemental_workshop_2_key",
            "elem2_stairs_door_close",
            near = HATCH,
            radius = 3,
            expectDialogue = true,
        )
        expectState(ElementalWorkshopII.HATCH)
        expectVarbit("elemental_quest_2_hatch", 1)
        locOp("elem2_stairs_door_open", "Climb-down", near = HATCH, radius = 3)
        expectLevel(2)
    }

    /** Quick guide "Making Repairs / The crane": schematics, the claw, the crane lowered. */
    private fun PlaythroughBuilder.theCrane(close: Close?) {
        locOp(
            "elem2_maintenance_book_crate",
            "Take-from",
            near = SCHEMATIC_CRATE,
            radius = 3,
            options = listOf("Crane schematic"),
            expectDialogue = true,
        )
        locOp(
            "elem2_maintenance_book_crate",
            "Take-from",
            near = SCHEMATIC_CRATE,
            radius = 3,
            options = listOf("Lever schematic"),
            expectDialogue = true,
        )
        expectCarrying("elemental_workshop_claw_book")
        expectCarrying("elemental_workshop_lever_book")
        // Both schematics must be read before the crates give up their parts.
        heldOp("elemental_workshop_claw_book", READ, expectDialogue = true)
        heldOp("elemental_workshop_lever_book", READ, expectDialogue = true)
        expectVarbit("elemental_quest_2_box_state", 3)
        // The two elemental bars, smelted in EW1's furnace.
        smeltBars()
        give("hammer")
        // Back upstairs: one bar on the EW1 workbench makes the claw.
        useOnLoc(
            "elemental_workshop_bar",
            "elemental_workshop_workbench",
            near = WORKBENCH,
            radius = 3,
            options = listOf("An elemental claw."),
            expectDialogue = true,
        )
        expectCarrying("elem_broken_finger")
        expectCarrying("elemental_workshop_bar", 1)
        // Western lever lowers the crane; the claw goes on the crane.
        locOp("elem2_fire_lever_2", "Pull", near = CRANE_LEVERS, radius = 4)
        useOnLoc(
            "elem_broken_finger",
            "elem2_crane_lava_down_broken",
            near = CRANE,
            radius = 3,
            expectDialogue = true,
            closeAt = if (close == Close.CLAW) CloseAt.Box else null,
        )
        // Saved before the box: a close keeps the claw fitted, and no claw comes back.
        expectState(ElementalWorkshopII.CLAW)
        expectNotCarrying("elem_broken_finger")
        expectVarbit("elemental_quest_2_fire_state", CRANE_EMPTY)
    }

    /**
     * Two elemental bars from EW1's workshop, the only place they are made: the water wheel and
     * bellows running, the furnace lit with lava, two elemental rocks' ore, then the ore and four
     * coal each in the furnace. The steps and coords are ElementalWorkshopIPlaythroughTest's (its
     * furnace and bellows `near` are that test's room centres, searched with a wide radius); the
     * two rocks are the quest's own spawns (quest npcs.toml).
     */
    private fun PlaythroughBuilder.smeltBars() {
        setLevel("mining", 20)
        setLevel("crafting", 20)
        // The water wheel: the east water controls, then the west ones, then the lever.
        locOp("elemental_workshop_valve_1_red", "Turn", near = EW1_EAST_VALVES, radius = 6)
        locOp("elemental_workshop_valve_1_red", "Turn", near = EW1_WEST_VALVES, radius = 6)
        locOp("elemental_workshop_water_lever", "Pull", near = EW1_WATER_WHEEL, radius = 10)
        expectVarbit("elemental_workshop_switch", 1)
        // The bellows: leather and a needle from the crates, thread brought; fixed, then on.
        locOp("elemental_workshop_box_7", "Search", near = EW1_LEATHER_CRATE, radius = 3)
        locOp("elemental_workshop_box_2", "Search", near = EW1_NEEDLE_CRATES, radius = 3)
        give("thread")
        locOp("elemental_workshop_bellows_noanim", "Fix", near = EW1_BELLOWS, radius = 16)
        locOp("elemental_workshop_air_lever", "Pull", near = EW1_BELLOWS, radius = 16)
        expectVarbit("elemental_workshop_bellows_switch", 1)
        // The furnace: the stone bowl, lava from the trough, into the furnace.
        locOp("elemental_workshop_box_4", "Search", near = EW1_BOWL_BOXES, radius = 3)
        useOnLoc("elemental_workshop_lava_bowl", "elemental_workshop_trough_1", EW1_FURNACE, radius = 16)
        useOnLoc("elemental_workshop_lava_bowl_full", "elemental_workshop_furnace_out", EW1_FURNACE, radius = 16)
        expectVarbit("elemental_workshop_fire", 1)
        // Two elemental rocks wake as earth elementals that drop the ore; each ore is smelted.
        give("bronze_pickaxe")
        give("coal", 8)
        for (rock in EW1_ROCKS) {
            npcOp("elem1_qip_earth_elemental_rock_version_rock", "Mine", at = rock, expectDialogue = false)
            npcKilled("elem1_qip_earth_elemental_rock_version", at = rock)
            pickUp("elemental_workshop_ore", near = rock, radius = 3, placeIfMissing = false)
            useOnLoc("elemental_workshop_ore", "elemental_workshop_furnace_lit", EW1_FURNACE, radius = 16)
        }
        expectCarrying("elemental_workshop_bar", 2)
        expectNotCarrying("elemental_workshop_ore")
        expectNotCarrying("coal")
    }

    /** Quick guide "The junction box" and "Pipes and cogs". */
    private fun PlaythroughBuilder.repairs(reachBugs: Boolean) {
        locOp("elem2_press_junction_box", "Open", near = JUNCTION_BOX, radius = 4, expectDialogue = true)
        expectVarbit("elemental_quest_2_earth_fixed", 1)
        // Authored crate contents: 4 medium cog, 6 large cog, 7 pipe, 8 small cog.
        for ((box, near) in PART_CRATES) {
            locOp("elemental_workshop_2_box_$box", "Search", near = near, radius = 3)
        }
        expectCarrying("elem2_spare_pipe")
        expectCarrying("elem2_smallgear")
        expectCarrying("elem2_medgear")
        expectCarrying("elem2_biggear")
        if (reachBugs) {
            useOnLoc(
                "elem2_spare_pipe",
                "elemental_piping_blue_broken",
                near = BROKEN_PIPING,
                radius = 4,
                expectDialogue = true,
            )
            expectNotCarrying("elem2_spare_pipe")
        } else {
            // Stands in for the repair the reach check refuses (the playthrough asserts it).
            setVarbit("elemental_quest_2_water_state", 1)
        }
        expectVarbit("elemental_quest_2_water_state", 1)
        useOnLoc("elem2_smallgear", "elem2_wind_pin_high", near = FAN_PINS, radius = 4, expectDialogue = true)
        if (reachBugs) {
            useOnLoc("elem2_medgear", "elem2_wind_pin_low", near = FAN_PINS, radius = 4, expectDialogue = true)
            expectNotCarrying("elem2_medgear")
        } else {
            // Stands in for the low pin the reach check refuses (the playthrough asserts it).
            setVarbit("elemental_quest_2_air_cog2", 2)
        }
        useOnLoc("elem2_biggear", "elem2_wind_pin_left", near = FAN_PINS, radius = 4, expectDialogue = true)
        expectNotCarrying("elem2_smallgear")
        expectNotCarrying("elem2_biggear")
    }

    /** Quick guide "Operating the machine": crane, press, water tank, drying. */
    private fun PlaythroughBuilder.operateTheMachine() {
        // The crane: the bar on the cart, raise (grab), rotate, lower + raise (lava), rotate,
        // lower (release) + raise.
        useOnNpc("elemental_workshop_bar", "elem2_cart_npc", at = CART, expectDialogue = false)
        expectVarbit("elemental_quest_2_jig_state", JIG_BAR)
        expectNotCarrying("elemental_workshop_bar")
        pullLift()
        expectVarbit("elemental_quest_2_jig_state", JIG_EMPTY)
        locOp("elem2_fire_lever_1", "Pull", near = CRANE_LEVERS, radius = 4)
        pullLift()
        pullLift()
        locOp("elem2_fire_lever_1", "Pull", near = CRANE_LEVERS, radius = 4)
        pullLift()
        pullLift()
        expectVarbit("elemental_quest_2_jig_state", JIG_HOT_BAR)
        pullCart()
        // The press flattens the hot bar.
        locOp("elem2_earth_lever_1", "Pull", near = PRESS_LEVER, radius = 4, expectDialogue = true)
        expectVarbit("elemental_quest_2_jig_state", JIG_FLAT_HOT)
        // Logging out mid-machine keeps the bar where it is.
        relog()
        expectVarbit("elemental_quest_2_jig_state", JIG_FLAT_HOT)
        expectVarbit("elemental_quest_2_jig_pos", AT_PRESS)
        expectVarbit("elemental_quest_2_fire_state", CRANE_EMPTY)
        pullCart()
        // The water tank: door open, rack in with the bar, door shut, fill, drain, door open,
        // rack the bar back onto the cart, door shut.
        pullWater()
        turnCorkscrew()
        turnCorkscrew()
        pullWater()
        turnValve("elem2_valve_1", FILL_VALVE)
        turnValve("elem2_valve_1", FILL_VALVE)
        turnValve("elem2_valve_2", DRAIN_VALVE)
        turnValve("elem2_valve_2", DRAIN_VALVE)
        pullWater()
        turnCorkscrew()
        turnCorkscrew()
        pullWater()
        expectVarbit("elemental_quest_2_jig_state", JIG_FLAT)
        pullCart()
        // Drying: the fan on (the bar turns white), then off.
        locOp("elem2_air_lever", "Pull", near = AIR_LEVER, radius = 4, expectDialogue = true)
        expectVarbit("elemental_quest_2_jig_state", JIG_PRIMED)
        locOp("elem2_air_lever", "Pull", near = AIR_LEVER, radius = 4, expectDialogue = true)
        pullCart()
    }

    /** Quick guide "Finishing up": the primed bar, the extractor gun, the mind helmet. */
    private fun PlaythroughBuilder.finishingUp(close: Close?) {
        npcOp(
            "elem2_cart_npc",
            "Take-from",
            at = CART,
            closeAt = if (close == Close.PRIMED_BAR) CloseAt.Box else null,
        )
        expectState(ElementalWorkshopII.PRIMED)
        expectCarrying("elem_primed_bar")
        expectVarbit("elemental_quest_2_jig_state", JIG_EMPTY)
        // Down the north-west stairs, through the east door, to the mind room.
        useOnLoc(
            "elem_primed_bar",
            "elem_extractor_gun_no_bar",
            near = GUN,
            radius = 4,
            expectDialogue = true,
        )
        expectNotCarrying("elem_primed_bar")
        locOp("elem_extractor_hat", "Operate", near = HAT, radius = 2)
        expectVarbit("elemental_quest_2_mind_jig", GUN_MIND_BAR)
        locOp(
            "elem_extractor_gun_bar_mind",
            "Take-from",
            near = GUN,
            radius = 4,
            expectDialogue = true,
            closeAt = if (close == Close.MIND_BAR) CloseAt.Box else null,
        )
        expectState(ElementalWorkshopII.MIND_BAR)
        expectCarrying("elem_mind_bar")
        expectVarbit("elemental_quest_2_mind_jig", 0)
        // Up both spiral stairs: the mind bar on the workbench, with the hammer and beaten book.
        useOnLoc(
            "elem_mind_bar",
            "elemental_workshop_workbench",
            near = WORKBENCH,
            radius = 3,
            expectDialogue = true,
            closeAt = if (close == Close.WORKBENCH) CloseAt.Box else null,
        )
        expectComplete()
        expectCarrying("elem_mind_helm")
        expectNotCarrying("elem_mind_bar")
        expectCarrying("elemental_workshop_helm_book")
    }

    private fun PlaythroughBuilder.pullLift() {
        locOp("elem2_fire_lever_2", "Pull", near = CRANE_LEVERS, radius = 4)
    }

    private fun PlaythroughBuilder.pullCart() {
        locOp("elem2_lever_3way", "Pull", near = CART_LEVER, radius = 4)
    }

    private fun PlaythroughBuilder.pullWater() {
        locOp("elem2_water_lever", "Pull", near = WATER_LEVER, radius = 4)
    }

    private fun PlaythroughBuilder.turnCorkscrew() {
        locOp("elem2_corkscrew", "Turn", near = CORKSCREW, radius = 2)
    }

    private fun PlaythroughBuilder.turnValve(valve: String, near: CoordGrid) {
        locOp(valve, "Turn", near = near, radius = 2, expectDialogue = true)
    }

    private companion object {
        val SCRIPTS = arrayOf(ElementalWorkshopII::class, ElementalWorkshopI::class)

        /** Held op label of the books, scroll and schematics. */
        const val READ = "Read|Study|Look-at|Inspect|Check"

        const val CRANE_EMPTY = 1
        const val JIG_EMPTY = 0
        const val JIG_BAR = 1
        const val JIG_HOT_BAR = 2
        const val JIG_FLAT_HOT = 3
        const val JIG_FLAT = 4
        const val JIG_PRIMED = 5
        const val AT_PRESS = 1
        const val GUN_MIND_BAR = 2

        // Real map locs (the packed map).
        val BOOKCASE = CoordGrid(3366, 3335, 0)
        /** elemental_workshop_2_boiler_multi, EW1's water room. */
        val MACHINERY = CoordGrid(2715, 9902, 0)
        /** elem2_stairs_door (the hatch multiloc), EW1's centre room. */
        val HATCH = CoordGrid(2719, 9890, 0)
        val WORKBENCH = CoordGrid(2717, 9887, 0)
        val SCHEMATIC_CRATE = CoordGrid(1952, 5148, 2)
        /** Western (raise / lower, 1953) and eastern (rotate, 1955) crane levers. */
        val CRANE_LEVERS = CoordGrid(1954, 5148, 2)
        val CRANE = CoordGrid(1952, 5143, 2)
        val JUNCTION_BOX = CoordGrid(1943, 5153, 3)
        val BROKEN_PIPING = CoordGrid(1953, 5168, 3)
        val FAN_PINS = CoordGrid(1959, 5157, 2)
        val CART_LEVER = CoordGrid(1953, 5151, 2)
        val PRESS_LEVER = CoordGrid(1950, 5153, 2)
        val WATER_LEVER = CoordGrid(1953, 5161, 2)
        val CORKSCREW = CoordGrid(1955, 5161, 2)
        val FILL_VALVE = CoordGrid(1949, 5161, 2)
        val DRAIN_VALVE = CoordGrid(1957, 5161, 2)
        val AIR_LEVER = CoordGrid(1959, 5154, 2)
        /** The mind room (level 0). */
        val GUN = CoordGrid(1962, 5148, 0)
        val HAT = CoordGrid(1962, 5150, 0)
        /** Ground floor (level 2) and catwalk (level 3) crates holding the parts. */
        val PART_CRATES =
            listOf(
                4 to CoordGrid(1959, 5149, 2),
                6 to CoordGrid(1941, 5158, 3),
                7 to CoordGrid(1957, 5141, 3),
                8 to CoordGrid(1947, 5160, 2),
            )
        /** The cart's spawn (npcs.toml: the multinpc base, 1952,5146,2). */
        val CART = coords("2_30_80_32_26")

        /* EW1's workshop, as ElementalWorkshopIPlaythroughTest has it (Wiki map where it has one). */
        val EW1_WATER_WHEEL = CoordGrid(2720, 9906, 0)
        val EW1_EAST_VALVES = CoordGrid(2726, 9906, 0)
        val EW1_WEST_VALVES = CoordGrid(2713, 9906, 0)
        val EW1_LEATHER_CRATE = CoordGrid(2713, 9898, 0)
        val EW1_NEEDLE_CRATES = CoordGrid(2700, 9887, 0)
        val EW1_BOWL_BOXES = CoordGrid(2724, 9894, 0)
        /** No Wiki map: the EW1 test's east (bellows) and south (furnace, lava) room centres. */
        val EW1_BELLOWS = CoordGrid(2740, 9888, 0)
        val EW1_FURNACE = CoordGrid(2720, 9872, 0)
        /** Two elemental rocks in the west cavern (quest npcs.toml spawns), far enough apart. */
        val EW1_ROCKS = listOf(coords("0_42_154_2_24"), coords("0_42_154_4_46"))
    }
}
