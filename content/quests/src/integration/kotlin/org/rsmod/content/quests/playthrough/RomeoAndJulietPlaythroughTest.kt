package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.romeojuliet.RomeoAndJuliet
import org.rsmod.content.quests.romeojuliet.RomeoAndJuliet.Companion.ROMEO_AND_JULIET

/**
 * Romeo & Juliet, one step per OSRS Wiki Quick guide step: Romeo in Varrock Square, Juliet's
 * message, Father Lawrence, the Apothecary's Cadava potion, Juliet drinks it, the crypt. Npc coords
 * are the world spawns (`npcs.toml`); Juliet is spawned as the multinpc base the world places.
 *
 * (F2pPart2PlaythroughTest has the same route; this file adds the hand-in interruption.)
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RomeoAndJulietPlaythroughTest {
    @Test
    fun GameTestState.`romeo and juliet playthrough`() =
        runPlaythrough(
            playthrough(ROMEO_AND_JULIET, RomeoAndJuliet::class) {
                toMessage()
                // Quick guide 3: give Juliet's message to Romeo.
                talk("romeo", options = listOf(OK_THANKS))
                expectState(RomeoAndJuliet.DELIVERED)
                expectNotCarrying("julietmessage")
                afterDelivered()
            }
        )

    /**
     * Interruption: closing Romeo's chat at the "You hand over Juliet's message" box. The delivery
     * runs after the section, so the message stays and a second talk delivers it once.
     */
    @Test
    fun GameTestState.`romeo and juliet close the message hand-in then talk again`() =
        runPlaythrough(
            playthrough(ROMEO_AND_JULIET, RomeoAndJuliet::class) {
                toMessage()
                talk("romeo", closeAt = CloseAt.Box)
                // Either outcome is consistent (kept and still 20, or delivered and 30); the
                // re-talk menu ends in "Ok, thanks." in both sections.
                talk("romeo", options = listOf(OK_THANKS))
                expectState(RomeoAndJuliet.DELIVERED)
                expectNotCarrying("julietmessage")
                afterDelivered()
            }
        )

    /** Quick guide 1-2: Romeo's request, then Juliet's message. */
    private fun PlaythroughBuilder.toMessage() {
        // Quick guide 1: Romeo in Varrock Square.
        talk(
            "romeo",
            at = ROMEO,
            options = listOf("Perhaps I could help to find her for you?", "Yes.", OK_THANKS),
        )
        expectState(RomeoAndJuliet.STARTED)
        // Quick guide 2: Juliet on her balcony (world spawn: the multinpc base).
        talk("juliet_multi_visible", at = JULIET)
        expectState(RomeoAndJuliet.MESSAGE)
        expectCarrying("julietmessage")
    }

    /** Quick guide 4-8: Father Lawrence, the Apothecary, Juliet's potion, the crypt. */
    private fun PlaythroughBuilder.afterDelivered() {
        // Quick guide 4: Father Lawrence in the church east of the palace.
        talk("father_lawrence", at = LAWRENCE)
        expectState(RomeoAndJuliet.LAWRENCE)
        // Quick guide 5-6: cadava berries, then the Apothecary makes the potion.
        give("cadavaberries")
        talk(
            "apothecary",
            at = APOTHECARY,
            options = listOf("Talk about something else.", "Talk about Romeo & Juliet."),
        )
        expectCarrying("cadava")
        expectNotCarrying("cadavaberries")
        expectState(RomeoAndJuliet.POTION_MADE)
        // Quick guide 7: the potion to Juliet.
        talk("juliet_multi_visible")
        expectState(RomeoAndJuliet.POTION_GIVEN)
        expectNotCarrying("cadava")
        // Quick guide 8: Romeo meets Juliet in the crypt (cutscene).
        talk("romeo")
        expectComplete()
    }

    private companion object {
        val ROMEO = coords("0_50_53_11_33")
        val JULIET = coords("1_49_53_23_34")
        val LAWRENCE = coords("0_50_54_54_29")
        val APOTHECARY = coords("0_49_53_59_12")
        const val OK_THANKS = "Ok, thanks."
    }
}
