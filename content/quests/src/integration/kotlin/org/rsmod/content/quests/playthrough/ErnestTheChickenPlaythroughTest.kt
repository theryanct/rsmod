package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.ernest.ErnestTheChicken
import org.rsmod.content.quests.ernest.ErnestTheChicken.Companion.ERNEST
import org.rsmod.map.CoordGrid

/**
 * Ernest the Chicken, one step per OSRS Wiki Quick guide step: Veronica outside Draynor Manor, the
 * poison and fish food, the basement lever puzzle and the oil can, the compost heap's key, the
 * poisoned fountain's pressure gauge, the closet's rubber tube, then Professor Oddenstein. Item
 * coords are the world spawns (`objs.toml`); the levers and the compost heap have unique names, so
 * a wide radius around a known spot finds them.
 *
 * The lever puzzle: after each Quick guide lever group, the door the guide goes through next must
 * be ajar (its `ernestdoor_*` varbit, from the quest's lever table). The doors themselves are not
 * walked through (TODO: their basement coords; the runner teleports next to the oil can). Not
 * covered: the bookcase passage and the ladder lever (not in the quest script).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ErnestTheChickenPlaythroughTest {
    @Test
    fun GameTestState.`ernest the chicken playthrough`() =
        runPlaythrough(
            playthrough(ERNEST, ErnestTheChicken::class) {
                toAllParts()
                // Talk to him again to give him the items.
                talk("professor_oddenstein")
                expectComplete()
                partsTaken()
                expectCarrying("coins", REWARD_COINS)
            }
        )

    /**
     * Interruption: the parts leave (and are saved) before the closing chat, so closing it mid-way
     * loses nothing; talking again finishes the quest.
     */
    @Test
    fun GameTestState.`ernest the chicken close the hand-in then talk again`() =
        runPlaythrough(
            playthrough(ERNEST, ErnestTheChicken::class) {
                toAllParts()
                talkAndClose("professor_oddenstein", closeAfter = 1)
                expectState(ErnestTheChicken.MET_PROFESSOR)
                partsTaken()
                talk("professor_oddenstein")
                expectComplete()
                expectCarrying("coins", REWARD_COINS)
            }
        )

    /** Quick guide: every step up to the hand-in (the professor met, all three parts held). */
    private fun PlaythroughBuilder.toAllParts() {
        // Talk to Veronica.
        talk("veronica", at = VERONICA, options = listOf("Aha, sounds like a quest. I'll help."))
        expectState(ErnestTheChicken.STARTED)
        // The poison (ground floor, south of the kitchen) and fish food (first floor).
        pickUp("poison", near = POISON, radius = 2)
        pickUp("fish_food", near = FISH_FOOD, radius = 2)
        useOnHeld("fish_food", "poison")
        expectCarrying("poisoned_fish_food")
        expectNotCarrying("poison")
        expectNotCarrying("fish_food")
        leverPuzzle()
        pickUp("oil_can", near = OIL_CAN, radius = 2)
        expectCarrying("oil_can")
        // The spade in the far eastern room; the compost heap behind the manor.
        // The spade spawn sits on a blocked tile the headless runner can't reach: give it.
        give("spade")
        locOp("hauntedcompostheap", "Search", near = MANOR, radius = 30)
        expectCarrying("closet_key")
        // The poisoned fish food in the fountain, then search it for the gauge.
        useOnLoc("poisoned_fish_food", "hauntedfountain", near = FOUNTAIN, radius = 4)
        expectNotCarrying("poisoned_fish_food")
        locOp("hauntedfountain", "Search", near = FOUNTAIN, radius = 4)
        expectCarrying("pressure_gauge")
        // The key opens the closet with the rubber tube.
        locOp("closet_door", "Open", near = RUBBER_TUBE, radius = 6)
        pickUp("rubber_tube", near = RUBBER_TUBE, radius = 2)
        expectCarrying("rubber_tube")
        // Professor Oddenstein at the top of the manor.
        talk(
            "professor_oddenstein",
            at = PROFESSOR,
            options =
                listOf("I'm looking for a guy called Ernest.", "Change him back this instant!"),
        )
        expectState(ErnestTheChicken.MET_PROFESSOR)
    }

    /** The Quick guide's lever sequence; each door it enters next must be ajar. */
    private fun PlaythroughBuilder.leverPuzzle() {
        // Pull levers B then A down; enter door 1.
        pull("leverb_up")
        pull("levera_up")
        expectDoor("4to7")
        // Pull lever D down; enter door 1.
        pull("leverd_up")
        expectDoor("4to7")
        // Pull levers B, then A up; enter doors 3, 4 and 5.
        pull("leverb_down")
        pull("levera_down")
        expectDoor("5to8")
        expectDoor("5to6")
        expectDoor("3to6")
        // Pull levers E, then F down; enter doors 6 and 7.
        pull("levere_up")
        pull("leverf_up")
        expectDoor("2to3")
        expectDoor("1to2")
        // Pull lever C down; enter doors 7 and 6.
        pull("leverc_up")
        expectDoor("1to2")
        expectDoor("2to3")
        // Pull lever E up; enter doors 6, 8 and 3.
        pull("levere_down")
        expectDoor("2to3")
        expectDoor("2to5")
        expectDoor("5to8")
        // Door 9 to the oil can.
        expectDoor("8to9")
        expectVarbit("ernestlever_a", 0)
        expectVarbit("ernestlever_b", 0)
        expectVarbit("ernestlever_c", 1)
        expectVarbit("ernestlever_d", 1)
        expectVarbit("ernestlever_e", 0)
        expectVarbit("ernestlever_f", 1)
    }

    /** [lever] is the variant now shown (`_up` to pull it down, `_down` to pull it up). */
    private fun PlaythroughBuilder.pull(lever: String) {
        locOp(lever, "Pull", near = BASEMENT, radius = 20)
    }

    private fun PlaythroughBuilder.expectDoor(rooms: String) {
        expectVarbit("ernestdoor_$rooms", 1)
    }

    private fun PlaythroughBuilder.partsTaken() {
        expectNotCarrying("pressure_gauge")
        expectNotCarrying("rubber_tube")
        expectNotCarrying("oil_can")
    }

    private companion object {
        val VERONICA = coords("0_48_52_38_2")
        val PROFESSOR = coords("2_48_52_39_39")
        val POISON = coords("0_48_52_25_38")
        val FISH_FOOD = coords("1_48_52_37_29")
        val OIL_CAN = coords("0_48_152_20_27")
        val RUBBER_TUBE = coords("0_48_52_39_39")
        val SPADE = coords("0_48_52_48_31")
        /** The middle of the basement's 3x3 rooms (the levers have unique names). */
        val BASEMENT = CoordGrid(3104, 9757, 0)
        /** The middle of the manor grounds (the compost heap has a unique name). */
        val MANOR = CoordGrid(3105, 3360, 0)
        /** The fountain in the south-west of the grounds (OSRS Wiki map pin). */
        val FOUNTAIN = CoordGrid(3087, 3334, 0)
        const val REWARD_COINS = 300
    }
}
