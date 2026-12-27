package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT

/**
 * [ifOffered]: a talk's option picked only if the menu offers it (a shared npc's quest chooser). On the Cook's start
 * (menu "What's wrong?" ..., "Yes." ..., then the ingredients' menu, "Actually, I know where to find this stuff."): offered, it is picked; not offered, the next listed label is matched
 * at that menu; left over with no menu for it, the step still passes. Must fail: the label after it missing still
 * fails with "option label not found", and the same label listed without the mark fails where the mark passes.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class IfOfferedOptionTest {
    @Test
    fun GameTestState.`an offered option is picked`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                talk("cook", at = COOK, options = listOf(ifOffered("What's wrong?"), "Yes.", KNOW))
                expectState(1)
            }
        )

    @Test
    fun GameTestState.`an option not offered is dropped and the next label matches`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                talk("cook", at = COOK, options = listOf(ifOffered(NOT_SHOWN), "What's wrong?", "Yes.", KNOW))
                expectState(1)
            }
        )

    @Test
    fun GameTestState.`an option never reached by a menu does not fail the step`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                talk("cook", at = COOK, options = listOf("What's wrong?", "Yes.", KNOW, ifOffered(NOT_SHOWN)))
                expectState(1)
            }
        )

    @Test
    fun GameTestState.`must fail - the label after it missing still fails`() {
        val e =
            assertThrows<PlaythroughFailure> {
                runPlaythrough(
                    playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                        talk("cook", at = COOK, options = listOf(ifOffered(NOT_SHOWN), "No such option here."))
                    }
                )
            }
        val message = e.message.orEmpty()
        assertTrue("option label not found: \"No such option here.\"" in message, "expected the missing label: $message")
    }

    @Test
    fun GameTestState.`must fail - the same label without the mark fails`() {
        val e =
            assertThrows<PlaythroughFailure> {
                runPlaythrough(
                    playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                        talk("cook", at = COOK, options = listOf(NOT_SHOWN, "What's wrong?", "Yes."))
                    }
                )
            }
        val message = e.message.orEmpty()
        assertTrue("option label not found: \"$NOT_SHOWN\"" in message, "expected the unmarked label to fail: $message")
    }

    private companion object {
        /** The Cook's spawn in Lumbridge Castle's kitchen (F2pPlaythroughTest). */
        val COOK = coords("0_50_50_8_15")
        /** A shared npc's chooser entry the Cook never shows (he is Cook's Assistant's alone here). */
        const val NOT_SHOWN = "Speak about Dragon Slayer II"
        /** The ingredients' menu after "Yes.": its last option closes it (F2pPlaythroughTest's Cook). */
        const val KNOW = "Actually, I know where to find this stuff."
    }
}
