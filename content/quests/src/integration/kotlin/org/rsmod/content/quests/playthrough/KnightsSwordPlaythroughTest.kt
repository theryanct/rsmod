package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.knightssword.KnightsSword
import org.rsmod.content.quests.knightssword.KnightsSword.Companion.KNIGHTS_SWORD
import org.rsmod.content.quests.reldo.Reldo

/**
 * The Knight's Sword played from scratch along the OSRS Wiki Quick guide route. Npc coords are the
 * world spawns (`content/quests/.../npcs.toml`), loc coords are the Wiki's map pins, and option
 * labels come from `knights_sword.dialogue`. Reldo's Talk-to (state 1 -> 2) lives in `Reldo.kt`,
 * so that script is loaded too.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class KnightsSwordPlaythroughTest {
    @Test
    fun GameTestState.`the knight's sword playthrough`() =
        runPlaythrough(
            playthrough(KNIGHTS_SWORD, KnightsSword::class, Reldo::class) {
                // Quick guide 1: the Squire in the White Knights' Castle courtyard. The Wiki's
                // last pick "Ok, I'll give it a go." is now the "Start ... quest?" Yes/No menu.
                talk(
                    "squire",
                    at = coords("0_46_52_33_14"),
                    options =
                        listOf(
                            "And how is life as a squire?",
                            "I can make a new sword if you like...",
                            "So would these dwarves make another one?",
                            "Yes.",
                        ),
                )
                expectState(STARTED)

                // Quick guide 2: Reldo in the Varrock Palace library (the spawned `reldo` base;
                // its reldo_normal / reldo_withbook variants carry the op). No menu here.
                talk("reldo", at = coords("0_50_54_10_39"))
                expectState(ASKED_RELDO)

                // Quick guide 3-4: Thurgo south of Port Sarim takes a redberry pie and asks for a
                // picture of the sword.
                give("redberry_pie")
                talk(
                    "thurgo",
                    at = coords("0_46_49_57_8"),
                    options =
                        listOf(
                            "Would you like a redberry pie?",
                            "Can you make a special sword for me?",
                        ),
                )
                expectNotCarrying("redberry_pie")
                expectState(GAVE_PIE)

                // Quick guide 5: back to the Squire, who points at Sir Vyvin's cupboard.
                talk("squire")
                expectState(GAVE_PIE)

                // Quick guide 6: open and search the cupboard in Sir Vyvin's bedroom (Wiki pin
                // 2984,3336, 2nd floor). Sir Vyvin catching the player isn't implemented.
                val cupboard = coords("2_46_52_40_8")
                locOp("vyvincupboardshut", "Open", near = cupboard)
                locOp("vyvincupboardopen", "Search", near = cupboard, expectDialogue = true)
                expectCarrying("knights_portrait")
                expectState(GAVE_PIE)

                // Quick guide 7: give Thurgo the portrait.
                talk("thurgo", options = listOf("About that sword..."))
                expectNotCarrying("knights_portrait")
                expectState(GAVE_PORTRAIT)

                // Quick guide 8-9: blurite under the cliff (Asgarnian Ice Dungeon, approx.
                // 3049,9566; if no rock is within the radius the runner places one and logs
                // WARN). Mining has no blurite row, so the quest's own fallback Mine handler runs,
                // live and here. It must refuse below Mining 10, then give an ore at 10.
                val blurite = coords("0_47_149_41_30")
                give("bronze_pickaxe")
                locOp("blurite_rock_1", "Mine", near = blurite, radius = 16)
                expectNotCarrying("blurite_ore")
                setLevel("mining", 10)
                locOp("blurite_rock_1", "Mine", near = blurite, radius = 16)
                expectCarrying("blurite_ore")
                // Iron bars are bought or smithed (gathering isn't under test).
                give("iron_bar", 2)

                // Quick guide 10: Thurgo makes the sword.
                talk("thurgo", options = listOf("Can you make that replacement sword now?"))
                expectNotCarrying("blurite_ore")
                expectNotCarrying("iron_bar")
                expectCarrying("faladian_sword")
                expectState(SWORD_MADE)

                // Quick guide 11: hand the sword to the Squire.
                talk("squire")
                expectNotCarrying("faladian_sword")
                expectComplete()
            }
        )

    private companion object {
        // KnightsSword has no named state constants; these mirror its KDoc (squire varp).
        const val STARTED = 1
        const val ASKED_RELDO = 2
        const val GAVE_PIE = 4
        const val GAVE_PORTRAIT = 5
        const val SWORD_MADE = 6
    }
}
