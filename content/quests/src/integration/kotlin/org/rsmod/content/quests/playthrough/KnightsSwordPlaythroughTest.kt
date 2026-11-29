package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.knightssword.KnightsSword
import org.rsmod.content.quests.knightssword.KnightsSword.Companion.KNIGHTS_SWORD
import org.rsmod.content.quests.reldo.Reldo
import org.rsmod.map.CoordGrid

/**
 * The Knight's Sword, one step per OSRS Wiki Quick guide step. Reldo's Talk-to (state 1 -> 2) is
 * the shared `Reldo` script, loaded with the quest; he is the `reldo` multinpc base.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class KnightsSwordPlaythroughTest {
    @Test
    fun GameTestState.`knights sword playthrough`() =
        runPlaythrough(
            playthrough(KNIGHTS_SWORD, KnightsSword::class, Reldo::class) {
                toMaterials()
                // Quick guide 7: Thurgo makes the sword.
                talk("thurgo", options = listOf("Can you make that replacement sword now?"))
                swordMade()
                // Quick guide 8: the sword to the squire.
                talk("squire")
                expectComplete()
                expectNotCarrying("faladian_sword")
            }
        )

    /*
     * BUG (interruption): Thurgo's sword box hook takes the blurite ore and iron bars and gives
     * the sword (KnightsSword.kt:183), but state 6 is only set after the conversation
     * (KnightsSword.kt:218). Closing the box leaves the sword in the inventory at state 5: the
     * squire keeps saying "before making the sword" and Thurgo wants new materials (stall). Fix:
     * set state 6 in the hook.
     */
    @Disabled("BUG: Knight's Sword stalls at state 5 if Thurgo's sword box is closed")
    @Test
    fun GameTestState.`knights sword close thurgos sword box then hand in`() =
        runPlaythrough(
            playthrough(KNIGHTS_SWORD, KnightsSword::class, Reldo::class) {
                toMaterials()
                talk(
                    "thurgo",
                    options = listOf("Can you make that replacement sword now?"),
                    interrupt = Interrupt.AtBox,
                )
                swordMade()
                talk("squire")
                expectComplete()
            }
        )

    /*
     * BUG (interruption): the squire's "You give the sword to the squire." box hook deletes the
     * sword (KnightsSword.kt:103), but the xp and completion run after the conversation
     * (KnightsSword.kt:133). Closing the box loses the sword at state 6; Thurgo only says "thanks"
     * from then on (stall). Fix: complete in the hook.
     */
    @Disabled("BUG: Knight's Sword sword lost if the squire's hand-in box is closed")
    @Test
    fun GameTestState.`knights sword close the squires hand-in then talk again`() =
        runPlaythrough(
            playthrough(KNIGHTS_SWORD, KnightsSword::class, Reldo::class) {
                toMaterials()
                talk("thurgo", options = listOf("Can you make that replacement sword now?"))
                swordMade()
                talk("squire", interrupt = Interrupt.AtBox)
                talk("squire")
                expectComplete()
            }
        )

    /** Quick guide 1-6: the squire, Reldo, Thurgo's pie, the portrait, then the materials. */
    private fun PlaythroughBuilder.toMaterials() {
        // The quest's skill requirement (Mining 10, for the blurite).
        setLevel(stats.mining, 10)
        // Quick guide 1: the squire in Falador Castle's courtyard.
        talk(
            "squire",
            at = SQUIRE,
            options =
                listOf(
                    "And how is life as a squire?",
                    "I can make a new sword if you like...",
                    "So would these dwarves make another one?",
                    "Yes.",
                ),
        )
        expectState(1)
        // Quick guide 2: Reldo in Varrock Palace's library.
        talk("reldo", at = RELDO)
        expectState(2)
        // Quick guide 3: a redberry pie for Thurgo, south of Port Sarim.
        give("redberry_pie")
        talk(
            "thurgo",
            at = THURGO,
            options =
                listOf("Would you like a redberry pie?", "Can you make a special sword for me?"),
        )
        expectState(4)
        expectNotCarrying("redberry_pie")
        // Quick guide 4: the squire about the picture.
        talk("squire")
        expectState(4)
        // Quick guide 5: Sir Vyvin's cupboard, Falador Castle second floor.
        locOp("vyvincupboardshut", "Open", near = CUPBOARD)
        locOp("vyvincupboardopen", "Search", near = CUPBOARD)
        expectCarrying("knights_portrait")
        // Quick guide 6: the portrait to Thurgo.
        talk("thurgo", options = listOf("About that sword..."))
        expectState(5)
        expectNotCarrying("knights_portrait")
        // Quick guide 7: blurite ore (mined under Thurgo's) and two iron bars.
        give("blurite_ore")
        give("iron_bar", 2)
    }

    private fun PlaythroughBuilder.swordMade() {
        expectState(6)
        expectCarrying("faladian_sword")
        expectNotCarrying("blurite_ore")
        expectNotCarrying("iron_bar")
    }

    private companion object {
        val SQUIRE = coords("0_46_52_33_14")
        val RELDO = coords("0_50_54_10_39")
        val THURGO = coords("0_46_49_57_8")
        /** Sir Vyvin's room, Falador Castle. */
        val CUPBOARD = CoordGrid(2985, 3337, 2)
    }
}
