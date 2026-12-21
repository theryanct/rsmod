package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.hauntedmine.HauntedMine
import org.rsmod.content.quests.hauntedmine.HauntedMine.Companion.HAUNTED_MINE
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.map.CoordGrid

/**
 * The Haunted Mine's lift, taken for real and walked from in strict mode (the server's own routes on the real map).
 * Wiki (Haunted Mine): "The lift will drop you into a pool of water... From the flooded chamber, walk south onto the
 * track... and follow the east track. Climb down the stairs"; "If you want to return to the upper levels, simply
 * return to the lift, click on it and you will automatically swim towards it."
 *
 * The lift used to land the player at 2725,4454, in the pool north of a row of blocked tiles at z 4453 (level 0 of the
 * raw map, nothing on the levels above): 120 tiles that join neither staircase (strict run 50797950450, step 44;
 * probe/hm-lift-bottom 50798941673).
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class HauntedMineLiftLandingTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - down the lift and south to the boss's stairs`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(HAUNTED_MINE, HauntedMine::class) {
                downTheLift()
                locOp("hauntedmine_dark_stairs_top", "Walk-down", near = BOSS_STAIRS, radius = 1)
                expectNear(BOSS_STAIRS_BOTTOM, radius = 1)
            }
        )
    }

    @Test
    fun GameTestState.`strict - down the lift and west to the crystal stairs, lit by the fungus`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(HAUNTED_MINE, HauntedMine::class) {
                give("glowing_fungus")
                downTheLift()
                locOp("hauntedmine_dark_stairs_top", "Walk-down", near = CRYSTAL_STAIRS, radius = 1)
                expectNear(CRYSTAL_STAIRS_BOTTOM, radius = 1)
            }
        )
    }

    @Test
    fun GameTestState.`strict - down the lift and back up it`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(HAUNTED_MINE, HauntedMine::class) {
                downTheLift()
                // Clicked from where the lift leaves the player, as a player does: the lift stands in the pool, past the
                // blocked edge, so no walk reaches it (Wiki: "click on it and you will automatically swim towards it").
                expectNear(LANDING, radius = 0)
                locOp("lift_flooded", "Go-up", near = FLOODED_LIFT, radius = 2, from = LANDING)
                expectNear(LIFT_TOP, radius = 1)
            }
        )
    }

    /** At the valve with the zealot's key: the key on it, then the lift down (HauntedMinePlaythroughTest). */
    private fun PlaythroughBuilder.downTheLift() {
        completeOtherQuest(PRIEST_IN_PERIL)
        forceState(HauntedMine.INSIDE)
        give("hauntedmine_lift_key")
        standAt(LIFT_VALVE, teleport = true)
        useOnLoc("hauntedmine_lift_key", "hauntedmine_lift_valve", near = LIFT_VALVE, expectDialogue = true)
        locOp("lift_side_l", "Go-down", near = LIFT_VALVE, expectDialogue = true)
        expectState(HauntedMine.LIFT)
    }

    private companion object {
        /** HauntedMinePlaythroughTest LIFT_VALVE. */
        val LIFT_VALVE = CoordGrid(2808, 4496, 0)
        /** Real-map locs (rev 243): the two dark stairs down and the flooded lift. */
        val BOSS_STAIRS = CoordGrid(2746, 4436, 0)
        val CRYSTAL_STAIRS = CoordGrid(2692, 4436, 0)
        val FLOODED_LIFT = CoordGrid(2726, 4456, 0)
        /** HauntedMine.kt: the stairs' feet and the lift's top. */
        val BOSS_STAIRS_BOTTOM = CoordGrid(2811, 4453, 0)
        val CRYSTAL_STAIRS_BOTTOM = CoordGrid(2758, 4453, 0)
        val LIFT_TOP = CoordGrid(2805, 4493, 0)
        /** HauntedMine.kt LIFT_BOTTOM: where the lift leaves the player. */
        val LANDING = CoordGrid(2724, 4452, 0)
    }
}
