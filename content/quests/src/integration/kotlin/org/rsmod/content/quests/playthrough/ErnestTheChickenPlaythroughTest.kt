package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.ernest.ErnestTheChicken
import org.rsmod.content.quests.ernest.ErnestTheChicken.Companion.ERNEST
import org.rsmod.map.CoordGrid

/**
 * Ernest the Chicken, one step per OSRS Wiki Quick guide step: Veronica outside Draynor Manor,
 * Professor Oddenstein on its top floor, and his three machine parts. The fountain (poisoned fish
 * food, then search) and the compost heap (spade) are played; the rubber tube (closet floor) and
 * the oil can (basement lever puzzle) are given, as gathering.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ErnestTheChickenPlaythroughTest {
    @Test
    fun GameTestState.`ernest the chicken playthrough`() =
        runPlaythrough(
            playthrough(ERNEST, ErnestTheChicken::class) {
                toParts()
                // Quick guide 6: the three parts to the professor.
                talk("professor_oddenstein")
                expectComplete()
                partsTaken()
                expectCarrying("coins", 300)
            }
        )

    /** Interruption: the parts are recorded before the professor's lines; talking again ends it. */
    @Test
    fun GameTestState.`ernest the chicken close the hand-in then talk again`() =
        runPlaythrough(
            playthrough(ERNEST, ErnestTheChicken::class) {
                toParts()
                talk("professor_oddenstein", interrupt = Interrupt.AfterPages(0))
                partsTaken()
                talk("professor_oddenstein")
                expectComplete()
                expectCarrying("coins", 300)
            }
        )

    /*
     * BUG (transcript): handing the parts in one at a time runs the "Returning the parts" section
     * (ErnestTheChicken.kt:171), which is empty in ernest_the_chicken.dialogue: the Wiki's
     * per-part lines are their own sections ("The pressure gauge", "The rubber tube", "The oil
     * can", "The rubber tube and pressure gauge", ...). The part is taken and saved, but the
     * professor says nothing. Fix: pick the section by the parts handed in so far.
     */
    @Disabled("BUG: Ernest the Chicken one-part hand-ins show no dialogue")
    @Test
    fun GameTestState.`ernest the chicken one part at a time`() =
        runPlaythrough(
            playthrough(ERNEST, ErnestTheChicken::class) {
                talk(
                    "veronica",
                    at = VERONICA,
                    options = listOf("Aha, sounds like a quest. I'll help."),
                )
                talk("professor_oddenstein", at = PROFESSOR, options = PROFESSOR_OPTIONS)
                give("oil_can")
                talk("professor_oddenstein")
                expectNotCarrying("oil_can")
                expectState(ErnestTheChicken.MET_PROFESSOR)
                give("rubber_tube")
                give("pressure_gauge")
                talk("professor_oddenstein")
                expectComplete()
            }
        )

    /** Quick guide 1-5: Veronica, the professor, the gauge and the key; tube and can given. */
    private fun PlaythroughBuilder.toParts() {
        // Quick guide 1: Veronica, outside Draynor Manor.
        talk("veronica", at = VERONICA, options = listOf("Aha, sounds like a quest. I'll help."))
        expectState(ErnestTheChicken.STARTED)
        // Quick guide 2: Professor Oddenstein, the manor's top floor.
        talk("professor_oddenstein", at = PROFESSOR, options = PROFESSOR_OPTIONS)
        expectState(ErnestTheChicken.MET_PROFESSOR)
        // Quick guide 3: poison the fish food, feed the fountain's piranhas, search it.
        give("poison")
        give("fish_food")
        useOnHeld("poison", "fish_food")
        expectCarrying("poisoned_fish_food")
        expectNotCarrying("poison")
        expectNotCarrying("fish_food")
        useOnLoc("poisoned_fish_food", "hauntedfountain", near = FOUNTAIN, radius = GARDEN_RADIUS)
        expectNotCarrying("poisoned_fish_food")
        locOp("hauntedfountain", "Search", near = FOUNTAIN, radius = GARDEN_RADIUS)
        expectCarrying("pressure_gauge")
        // Quick guide 4: the closet key from the compost heap (with a spade).
        give("spade")
        locOp("hauntedcompostheap", "Search", near = COMPOST, radius = GARDEN_RADIUS)
        expectCarrying("closet_key")
        // Quick guide 4-5: the rubber tube (closet) and the oil can (basement puzzle).
        give("rubber_tube")
        give("oil_can")
    }

    private fun PlaythroughBuilder.partsTaken() {
        expectNotCarrying("pressure_gauge")
        expectNotCarrying("rubber_tube")
        expectNotCarrying("oil_can")
    }

    private companion object {
        val VERONICA = coords("0_48_52_38_2")
        val PROFESSOR = coords("2_48_52_39_39")
        val PROFESSOR_OPTIONS =
            listOf("I'm looking for a guy called Ernest.", "Change him back this instant!")
        val FOUNTAIN = CoordGrid(3088, 3335, 0)
        val COMPOST = CoordGrid(3086, 3361, 0)
        const val GARDEN_RADIUS = 16
    }
}
