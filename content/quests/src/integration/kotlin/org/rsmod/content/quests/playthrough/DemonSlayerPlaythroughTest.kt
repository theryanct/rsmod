package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.demonslayer.DemonSlayer
import org.rsmod.content.quests.demonslayer.DemonSlayer.Companion.DEMON_SLAYER

/**
 * Demon Slayer. Regression (Ryan 2026-11-28): the quest never started (only the last option of a
 * three-menu chat started it) and the incantation read "[word 1]... [word 2]...". Paying Aris now
 * starts it and rolls the words the vision recites.
 *
 * Not covered here: the stone circle (an area trigger spawns Delrith; the DSL has no walk step)
 * and Banish with the right/wrong words.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DemonSlayerPlaythroughTest {
    @Test
    fun GameTestState.`demon slayer start and silverlight`() =
        runPlaythrough(
            playthrough(DEMON_SLAYER, DemonSlayer::class) {
                give("coins", 1)
                // Quick guide 1: pay Aris in Varrock square, hear the vision, accept.
                talk(
                    "aris",
                    at = coords("0_50_53_3_32"),
                    options =
                        listOf(
                            "Yes.",
                            "So how did Wally kill Delrith?",
                            "Okay, thanks. I'll do my best to stop the demon.",
                        ),
                )
                expectState(1)
                expectNotCarrying("coins")
                // Quick guide 2-5: the three keys (Rovin, the kitchen drain, Traiborn's bones).
                give("silverlight_key_1")
                give("silverlight_key_2")
                give("silverlight_key_3")
                // Quick guide 6: Sir Prysin opens the case.
                talk("sir_prysin", at = coords("0_50_54_3_16"))
                expectState(2)
                expectCarrying("silverlight")
            }
        )

    /** Leaving after paying (no last menu) still starts the quest. */
    @Test
    fun GameTestState.`demon slayer starts when paying aris`() =
        runPlaythrough(
            playthrough(DEMON_SLAYER, DemonSlayer::class) {
                give("coins", 1)
                talkAndClose(
                    "aris",
                    closeAfter = 4,
                    options = listOf("Yes."),
                    at = coords("0_50_53_3_32"),
                )
                expectState(1)
            }
        )
}
