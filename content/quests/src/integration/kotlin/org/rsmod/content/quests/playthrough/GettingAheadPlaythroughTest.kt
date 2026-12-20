package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.gettingahead.GettingAhead
import org.rsmod.content.quests.gettingahead.GettingAhead.Companion.GETTING_AHEAD
import org.rsmod.map.CoordGrid

/**
 * Getting Ahead, one step per OSRS Wiki Quick guide step. Mary spawns as the `ga_mary` multinpc
 * base (the quest binds its `ga_mary_1op` / `ga_mary_2op` children).
 *
 * Not driven: following the flour trail (the cave is entered where it ends), and gathering the clay, fur, dye,
 * planks and nails (given). The Headless Beast dies of one hit here; his real fight is HeadlessBeastFightTest.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GettingAheadPlaythroughTest {
    @Test
    fun GameTestState.`getting ahead playthrough`() =
        runPlaythrough(
            playthrough(GETTING_AHEAD, GettingAhead::class, TempSpawnsScript::class) {
                toBeast()
                killSpawned("ga_beast", near = BEAST)
                afterBeast()
            }
        )

    /** Turning Gordon down leaves the quest unstarted. */
    @Test
    fun GameTestState.`getting ahead declined start`() =
        runPlaythrough(
            playthrough(GETTING_AHEAD, GettingAhead::class) {
                setLevel("crafting", 30)
                setLevel("construction", 26)
                talk("ga_gordon", at = GORDON, options = listOf("Need a hand with anything?", "No."))
                expectState(0)
            }
        )

    internal companion object {
        /** The quest up to the Headless Beast, who waits in the cave at the Kebos Lowlands mine and attacks. */
        fun PlaythroughBuilder.toBeast() {
            // Requirements: 30 Crafting, 26 Construction.
            setLevel("crafting", 30)
            setLevel("construction", 26)
            // Starting out: Gordon, south of the Farming Guild.
            talk("ga_gordon", at = GORDON, options = listOf("Need a hand with anything?", "Yes."))
            expectState(GettingAhead.STARTED)
            // Mary, inside the main building.
            talk("ga_mary", at = MARY)
            expectState(GettingAhead.MARY)
            // Tracking down the beast: flour on the cattle gate.
            give("pot_flour")
            useOnLoc(
                "pot_flour",
                "ga_fencegate_l",
                near = FLOUR_GATE,
                radius = 10,
                expectDialogue = true,
            )
            expectState(GettingAhead.FLOURED)
            expectNotCarrying("pot_flour")
            expectCarrying("pot_empty")
            locOp("ga_cave", "Enter", near = CAVE)
            expectNpc("ga_beast", near = BEAST, radius = 6)
        }

        /** From his death to the end of the quest. */
        fun PlaythroughBuilder.afterBeast() {
            expectState(GettingAhead.KILLED)
            // Gordon won't pay for a beast with no head.
            talk("ga_gordon")
            expectState(GettingAhead.REFUSED)
            // Making the fake head: Mary's idea.
            talk("ga_mary")
            expectState(GettingAhead.FAKE)
            give("softclay")
            give("knife")
            useOnHeld("knife", "softclay", expectDialogue = true)
            expectState(GettingAhead.CLAY_MADE)
            expectCarrying("ga_clayhead")
            expectNotCarrying("softclay")
            talk("ga_gordon")
            expectState(GettingAhead.CLAY_SHOWN)
            give("fur")
            give("needle")
            give("thread")
            useOnHeld("ga_clayhead", "fur", expectDialogue = true)
            expectState(GettingAhead.FUR_MADE)
            expectCarrying("ga_furhead")
            expectNotCarrying("ga_clayhead")
            talk("ga_gordon")
            expectState(GettingAhead.FUR_SHOWN)
            give("reddye")
            useOnHeld("ga_furhead", "reddye", expectDialogue = true)
            expectState(GettingAhead.BLOODY_MADE)
            expectCarrying("ga_bloodhead")
            talk("ga_gordon")
            expectState(GettingAhead.MOUNT)
            // Mount the head south of the stairs: two planks, six nails, hammer and saw.
            give("hammer")
            give("poh_saw")
            give("woodplank", 2)
            give("nails_iron", 6)
            locOp(
                "ga_mounted_head_hotspot",
                "Build",
                near = HEAD_SPACE,
                expectDialogue = true,
            )
            expectState(GettingAhead.MOUNTED)
            expectNotCarrying("ga_bloodhead")
            expectNotCarrying("woodplank")
            // Gordon one more time: 3,000 coins.
            talk("ga_gordon")
            expectComplete()
            expectCarrying("coins", 3000)
        }

        val GORDON = coords("0_19_57_31_40")
        val MARY = coords("0_19_57_23_32")
        /** The start of the Wiki's flour trail (1255,3684), by the cattle gate. */
        val FLOUR_GATE = coords("0_19_57_39_36")
        /** `GettingAhead.BEAST_SPAWN`. */
        val BEAST = CoordGrid(1191, 10021, 0)
        /** The cave at the end of the trail, and where leaving it puts the player. */
        val CAVE = CoordGrid(1211, 3646, 0)
        /** Wiki "Mounted Head Space (Getting Ahead)" (1240,3683). */
        val HEAD_SPACE = coords("0_19_57_24_35")
    }
}
