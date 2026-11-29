package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.doricsquest.DoricsQuest
import org.rsmod.content.quests.doricsquest.DoricsQuest.Companion.DORICS_QUEST

/**
 * Doric's Quest, one step per OSRS Wiki Quick guide step: Doric north of Falador wants 6 clay, 4
 * copper ore and 2 iron ore.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DoricsQuestPlaythroughTest {
    @Test
    fun GameTestState.`dorics quest playthrough`() =
        runPlaythrough(
            playthrough(DORICS_QUEST, DoricsQuest::class) {
                // Quick guide 1: Doric (empty-handed, his list ends in a menu: leave it).
                talk("doric", at = DORIC, options = START_EMPTY_HANDED)
                expectState(DoricsQuest.STARTED)
                // Quick guide 2-3: mine the ores and hand them in.
                giveMaterials()
                talk("doric")
                expectComplete()
                materialsTaken()
                expectCarrying("coins", 180)
            }
        )

    /*
     * BUG (transcript runner, bare `above`): "Talking to Doric without all of the materials" has
     * the menu [Where can I find those?, Certainly, I'll be right back!] with only `action above`
     * under each. QuestDialogueRunner looks for an earlier same-label option only in the section
     * being run (QuestDialogue.kt `sameLabelEarlier`, root = this section), finds none, and
     * re-shows the menu (QuestDialogue.kt:276): neither option leaves it, so an empty-handed
     * re-talk can only be closed. OSRS: "Certainly, I'll be right back!" ends the chat. Fix: look
     * up the same-label branch across the quest's sections (it is in "Starting off").
     */
    @Test
    fun GameTestState.`dorics quest talk again without the materials`() =
        runPlaythrough(
            playthrough(DORICS_QUEST, DoricsQuest::class) {
                talk("doric", at = DORIC, options = START_EMPTY_HANDED)
                talk("doric", options = listOf("Certainly, I'll be right back!"))
                expectState(DoricsQuest.STARTED)
            }
        )

    /** Carrying the materials already: one conversation starts and finishes it. */
    @Test
    fun GameTestState.`dorics quest materials already held`() =
        runPlaythrough(
            playthrough(DORICS_QUEST, DoricsQuest::class) {
                giveMaterials()
                talk("doric", at = DORIC, options = listOf("I wanted to use your anvils.", "Yes."))
                expectComplete()
                materialsTaken()
                expectCarrying("coins", 180)
            }
        )

    /*
     * BUG (transcript/runner): in dorics_quest.dialogue "Starting off", the `select` after "Yes."
     * sits at depth 3 with its two options at depth 4, so QuestDialogue.parse makes them children
     * of the Select node; QuestDialogueRunner only reads a Select's title (QuestDialogue.kt:219),
     * so "Where can I find those?" / "Certainly, I'll be right back!" is never shown and the chat
     * just ends after Doric's list. OSRS shows the menu. Fix: re-indent the transcript (options at
     * the select's depth) or have the runner run a Select's children as its menu.
     */
    @Test
    fun GameTestState.`dorics quest start menu`() =
        runPlaythrough(
            playthrough(DORICS_QUEST, DoricsQuest::class) {
                talk(
                    "doric",
                    at = DORIC,
                    options =
                        listOf(
                            "I wanted to use your anvils.",
                            "Yes.",
                            "Certainly, I'll be right back!",
                        ),
                )
                expectState(DoricsQuest.STARTED)
            }
        )

    /**
     * Regression (interruption): closing the hand-in box must still complete the quest (the
     * materials leave at the box; the reward runs in `finally`).
     */
    @Test
    fun GameTestState.`dorics quest close the hand-in still completes`() =
        runPlaythrough(
            playthrough(DORICS_QUEST, DoricsQuest::class) {
                talk("doric", at = DORIC, options = START_EMPTY_HANDED)
                giveMaterials()
                // The hand-in box completes the quest (reward in `finally`), so closing there
                // still finishes it; a second Talk-to would go to Doric's post-quest chat
                // (Companions module, not loaded here).
                talk("doric", closeAt = CloseAt.Box)
                expectComplete()
                materialsTaken()
                expectCarrying("coins", 180)
            }
        )

    /**
     * Regression (use-on hand-in): using the clay on Doric hands the materials in like Talk-to
     * does (his Talk-to is a QuestTalk registration; the binding dispatches through it).
     */
    @Test
    fun GameTestState.`dorics quest use the clay on doric`() =
        runPlaythrough(
            playthrough(DORICS_QUEST, DoricsQuest::class) {
                talk("doric", at = DORIC, options = START_EMPTY_HANDED)
                giveMaterials()
                useOnNpc("clay", "doric")
                expectComplete()
                materialsTaken()
            }
        )

    private fun PlaythroughBuilder.giveMaterials() {
        give("clay", 6)
        give("copper_ore", 4)
        give("iron_ore", 2)
    }

    private fun PlaythroughBuilder.materialsTaken() {
        expectNotCarrying("clay")
        expectNotCarrying("copper_ore")
        expectNotCarrying("iron_ore")
    }

    private companion object {
        val DORIC = coords("0_46_53_8_60")
        const val RIGHT_BACK = "Certainly, I'll be right back!"
        val START_EMPTY_HANDED = listOf("I wanted to use your anvils.", "Yes.", RIGHT_BACK)
    }
}
