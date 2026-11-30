package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.dwarfcannon.DwarfCannon
import org.rsmod.content.quests.dwarfcannon.DwarfCannon.Companion.DWARF_CANNON
import org.rsmod.map.CoordGrid

/**
 * Dwarf Cannon, one step per OSRS Wiki Quick guide step: Captain Lawgof at the Coal Truck outpost,
 * the watchtower, the Goblin Cave, the toolkit interface and Nulodion at the Dwarven Mine.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DwarfCannonPlaythroughTest {
    @Test
    fun GameTestState.`dwarf cannon playthrough`() =
        runPlaythrough(
            playthrough(DWARF_CANNON, DwarfCannon::class) {
                toRemainsTaken()
                // Quick guide 4: the remains back to Lawgof.
                talk("lawgof2")
                expectState(DwarfCannon.REMAINS_GIVEN)
                expectNotCarrying("mcannonremains")
                toCannonFixed()
                // Quick guide 8: Nulodion at the Dwarven Mine's entrance.
                talk("lawgof2", options = listOf("Okay then, just for you!"))
                expectState(DwarfCannon.SENT_TO_NULODION)
                talk("nulodion", at = NULODION)
                expectState(DwarfCannon.MOULD_GIVEN)
                expectCarrying("ammo_mould")
                expectCarrying("nulodions_notes")
                // Quick guide 9: back to Lawgof.
                talk("lawgof2")
                expectComplete()
                expectNotCarrying("nulodions_notes")
                expectCarrying("ammo_mould")
            }
        )

    /** Interruption: closing at the remains hand-in keeps them; talking again hands them in. */
    @Test
    fun GameTestState.`dwarf cannon close the remains hand-in then talk again`() =
        runPlaythrough(
            playthrough(DWARF_CANNON, DwarfCannon::class) {
                toRemainsTaken()
                talk("lawgof2", closeAt = CloseAt.Box)
                talk("lawgof2")
                expectState(DwarfCannon.REMAINS_GIVEN)
                expectNotCarrying("mcannonremains")
            }
        )

    /** Regression (use-on hand-in): Nulodion's notes used on Lawgof finish the quest too. */
    @Test
    fun GameTestState.`dwarf cannon use the notes on lawgof`() =
        runPlaythrough(
            playthrough(DWARF_CANNON, DwarfCannon::class) {
                // Skips the playthrough to Nulodion's hand-over (covered above).
                forceState(DwarfCannon.MOULD_GIVEN)
                give("ammo_mould")
                give("nulodions_notes")
                useOnNpc("nulodions_notes", "lawgof2", at = LAWGOF)
                expectComplete()
                expectNotCarrying("nulodions_notes")
                expectCarrying("ammo_mould")
            }
        )

    /** Quick guide 1-3: Lawgof's railings, then Gilob's remains from the watchtower. */
    private fun PlaythroughBuilder.toRemainsTaken() {
        // A failed repair hurts for 0-2; the repairs below retry until each one holds.
        setLevel("hitpoints", 99)
        talk("lawgof2", at = LAWGOF, options = listOf("Yes."))
        expectState(DwarfCannon.STARTED)
        expectCarrying("mcannonrailing1_obj", RAILINGS)
        expectCarrying("hammer")
        for (railing in 1..RAILINGS) {
            locOpUntil(
                "mcannonrailing$railing",
                "Inspect",
                near = LAWGOF,
                obj = "mcannonrailing1_obj",
                count = RAILINGS - railing,
                radius = OUTPOST_RADIUS,
            )
        }
        expectState(DwarfCannon.RAILINGS_FIXED)
        expectNotCarrying("mcannonrailing1_obj")
        talk("lawgof2")
        expectState(DwarfCannon.SENT_TO_TOWER)
        // Top of the watchtower.
        locOp("mcannonremains_location", "Take", near = TOWER_TOP)
        expectState(DwarfCannon.SENT_TO_TOWER) // QH 3 until handed over
        expectCarrying("mcannonremains")
    }

    /** Quick guide 5-7: Lollk in the Goblin Cave, the toolkit, the cannon's three parts. */
    private fun PlaythroughBuilder.toCannonFixed() {
        // Lollk's crate (real map 2571,9850), 50 tiles from the cave entrance spot.
        locOp("mcannoncrateboy", "Search", near = CoordGrid(2571, 9850, 0), radius = 3)
        expectState(DwarfCannon.LOLLK_FOUND)
        talk("lawgof2", options = listOf("Okay, I'll see what I can do."))
        expectState(DwarfCannon.TOOLKIT)
        expectCarrying("mcannontoolkit")
        // Use the toolkit on the broken cannon: pliers on the safety switch, the hooked tool on
        // the spring, the toothed tool on the gear.
        useOnLoc("mcannontoolkit", "broken_multicannon", near = LAWGOF, radius = OUTPOST_RADIUS)
        ifButton("mcannon_interface:mcannon_tool2")
        ifButton("mcannon_interface:mcannon_safety")
        ifButton("mcannon_interface:mcannon_tool3")
        ifButton("mcannon_interface:mcannon_spring")
        ifButton("mcannon_interface:mcannon_tool1")
        ifButton("mcannon_interface:mcannon_gear")
        expectState(DwarfCannon.CANNON_FIXED)
    }

    private companion object {
        val LAWGOF = coords("0_40_54_7_6")
        val NULODION = coords("0_47_53_4_60")
        val TOWER_TOP = CoordGrid(2570, 3444, 2)
        /** Inside the Goblin Cave, by the entrance. */
        val CAVE = CoordGrid(2621, 9797, 0)
        const val RAILINGS = 6
        // The outpost railings reach 17 tiles north of Lawgof (mcannonrailing1 at 2555,3479).
        const val OUTPOST_RADIUS = 24
        const val CAVE_RADIUS = 32
    }
}
