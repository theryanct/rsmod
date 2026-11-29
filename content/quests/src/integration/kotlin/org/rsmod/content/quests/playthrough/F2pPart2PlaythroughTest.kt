package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.doricsquest.DoricsQuest
import org.rsmod.content.quests.doricsquest.DoricsQuest.Companion.DORICS_QUEST

/**
 * More F2P quests played from scratch, in the order a new player meets them (Doric's Quest, Dragon
 * Slayer I, Below Ice Mountain, Romeo & Juliet, Demon Slayer): one step per OSRS Wiki Quick guide
 * step. Npc coords are the world spawns (`npcs.toml`); option labels are the menus the quest's
 * transcript shows. Each quest also closes one conversation mid-chat and re-talks (no lost items,
 * no stall).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class F2pPart2PlaythroughTest {
    @Test
    fun GameTestState.`dorics quest playthrough`() =
        runPlaythrough(
            playthrough(DORICS_QUEST, DoricsQuest::class) {
                val doric = coords("0_46_53_8_60")
                // Interruption: close the first chat right after the opening menu. Nothing starts.
                talkAndClose(
                    "doric",
                    closeAfter = 2,
                    at = doric,
                    options = listOf("I wanted to use your anvils."),
                )
                expectState(0)
                // Quick guide: talk to Doric north of Falador and agree to fetch the materials.
                // He hands over a bronze pickaxe ("Take this pickaxe with you").
                talk(
                    "doric",
                    options =
                        listOf(
                            "I wanted to use your anvils.",
                            "Yes.",
                            "Certainly, I'll be right back!",
                        ),
                )
                expectState(DoricsQuest.STARTED)
                expectCarrying("bronze_pickaxe")
                // Empty-handed: he repeats the list, the quest stays where it is.
                talk("doric", options = listOf("Where can I find those?"))
                expectState(DoricsQuest.STARTED)
                expectCarrying("bronze_pickaxe")
                // Quick guide: 6 clay, 4 copper ore, 2 iron ore (un-noted), then hand them in.
                give("clay", 6)
                give("copper_ore", 4)
                give("iron_ore", 2)
                talk("doric")
                expectComplete()
                expectNotCarrying("clay")
                expectNotCarrying("copper_ore")
                expectNotCarrying("iron_ore")
                expectCarrying("coins", 180)
            }
        )
}
