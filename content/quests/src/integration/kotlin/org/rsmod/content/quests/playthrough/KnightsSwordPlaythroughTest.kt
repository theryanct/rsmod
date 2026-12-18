package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.knightssword.KnightsSword
import org.rsmod.content.quests.knightssword.KnightsSword.Companion.KNIGHTS_SWORD
import org.rsmod.content.quests.reldo.Reldo
import org.rsmod.map.CoordGrid

/**
 * The Knight's Sword, one step per OSRS Wiki Quick guide step: the Squire in the White Knights'
 * Castle, Reldo in the Varrock Palace library, Thurgo south of Port Sarim (a redberry pie), Sir
 * Vyvin's cupboard (the portrait), Thurgo again, blurite (mined from the Ice Dungeon rock) and
 * iron bars, the sword to the Squire.
 * Npc coords are the world spawns (`npcs.toml`); the cupboard is the Wiki map's. Reldo's Talk-to
 * lives in `reldo/Reldo.kt` (shared with Shield of Arrav), so that script is loaded too.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class KnightsSwordPlaythroughTest {
    @Test
    fun GameTestState.`knights sword playthrough`() =
        runPlaythrough(
            playthrough(KNIGHTS_SWORD, KnightsSword::class, Reldo::class) {
                setLevel("mining", 10)
                // Quick guide 1: the Squire.
                talk("squire", at = SQUIRE, options = SQUIRE_START)
                expectState(STARTED)
                // Quick guide 2: Reldo (the world spawns the `reldo` multinpc base).
                talk("reldo", at = RELDO)
                expectState(RELDO_ASKED)
                fromThurgo()
                swordMade(closeAtBox = false)
                squireHandIn()
            }
        )

    /*
     * The same route from Reldo's answer on (state 2): suspected missing `QuestTalk.forwardBase`
     * for Reldo (Reldo.kt:33 binds Talk-to only on `reldo_normal` / `reldo_withbook`, its KDoc
     * says the spawned `reldo` base has no ops). This keeps Thurgo, the cupboard and the Squire
     * covered either way; the full route above tells whether Reldo answers.
     */
    @Test
    fun GameTestState.`knights sword from thurgo`() =
        runPlaythrough(
            playthrough(KNIGHTS_SWORD, KnightsSword::class, Reldo::class) {
                setLevel("mining", 10)
                // Past the Squire and Reldo (see the full route).
                forceState(RELDO_ASKED)
                fromThurgo()
                swordMade(closeAtBox = false)
                squireHandIn()
            }
        )

    /**
     * Interruption: closing at Thurgo's "makes you a sword" box (the materials leave there; the
     * state advance is in `finally`) keeps the sword and state 6; the Squire then finishes it.
     */
    @Test
    fun GameTestState.`knights sword close the sword box then hand in`() =
        runPlaythrough(
            playthrough(KNIGHTS_SWORD, KnightsSword::class, Reldo::class) {
                setLevel("mining", 10)
                forceState(RELDO_ASKED)
                fromThurgo()
                swordMade(closeAtBox = true)
                squireHandIn()
            }
        )

    /** Quick guide 3-7: the pie for Thurgo, the Squire, the portrait, the portrait to Thurgo. */
    private fun PlaythroughBuilder.fromThurgo() {
        // Quick guide 3: Thurgo and a redberry pie.
        give("redberry_pie")
        talk(
            "thurgo",
            at = THURGO,
            options =
                listOf("Would you like a redberry pie?", "Can you make a special sword for me?"),
        )
        expectState(PIE_GIVEN)
        expectNotCarrying("redberry_pie")
        // Quick guide 4 ("Something else.") is a Giant Dwarf-era menu this transcript lacks.
        // Quick guide 5: back to the Squire, who mentions the portrait.
        talk("squire", at = SQUIRE)
        expectState(PORTRAIT_HUNT)
        // Quick guide 6: Sir Vyvin's cupboard, second floor. Not done in the quest: Sir Vyvin
        // catching the player, so nothing to dodge here.
        locOp("vyvincupboardshut", "Open", near = CUPBOARD, radius = 3)
        locOp("vyvincupboardopen", "Search", near = CUPBOARD, radius = 3, expectDialogue = true)
        expectCarrying("knights_portrait")
        // Quick guide 7: the portrait to Thurgo.
        talk("thurgo", options = listOf("About that sword..."))
        expectState(PORTRAIT_GIVEN)
        expectNotCarrying("knights_portrait")
    }

    /**
     * Quick guide 8-10: blurite mined for real (the quest's own Mine handler on the blurite rock,
     * Mining 10, a pickaxe) and two iron bars (supplies); Thurgo smiths.
     */
    private fun PlaythroughBuilder.swordMade(closeAtBox: Boolean) {
        give("bronze_pickaxe")
        locOp("blurite_rock_1", "Mine", near = BLURITE_ROCK, radius = 2)
        expectCarrying("blurite_ore")
        give("iron_bar", 2)
        if (closeAtBox) {
            talk("thurgo", options = listOf(REPLACEMENT_NOW), closeAt = CloseAt.Box)
        } else {
            talk("thurgo", options = listOf(REPLACEMENT_NOW))
        }
        expectState(SWORD_MADE)
        expectCarrying("faladian_sword")
        expectNotCarrying("blurite_ore")
        expectNotCarrying("iron_bar")
    }

    /** Quick guide 11: the sword to the Squire. */
    private fun PlaythroughBuilder.squireHandIn() {
        talk("squire", at = SQUIRE)
        expectComplete()
        expectNotCarrying("faladian_sword")
    }

    private companion object {
        /** The `squire` varp's stages (KnightsSword's KDoc). */
        const val STARTED = 1
        const val RELDO_ASKED = 2
        const val PIE_GIVEN = 4
        // Quest Helper's values (QH sync): 5 the portrait hunt, 6 the sword (given the portrait,
        // and still 6 once made).
        const val PORTRAIT_HUNT = 5
        const val PORTRAIT_GIVEN = 6
        const val SWORD_MADE = 6

        val SQUIRE = coords("0_46_52_33_14")
        val RELDO = coords("0_50_54_10_39")
        val THURGO = coords("0_46_49_57_8")
        /** Sir Vyvin's cupboard, White Knights' Castle second floor (Wiki map 2984,3336 L2). */
        val CUPBOARD = CoordGrid(2984, 3336, 2)
        /**
         * Quest Helper's mineBlurite step: blurite_rock_1 in the Asgarnian Ice Dungeon's eastern
         * cavern (qh_steps.tsv / qh_loc_sites.tsv: 3049,9566,0).
         */
        val BLURITE_ROCK = CoordGrid(3049, 9566, 0)

        const val REPLACEMENT_NOW = "Can you make that replacement sword now?"
        val SQUIRE_START =
            listOf(
                "And how is life as a squire?",
                "I can make a new sword if you like...",
                "So would these dwarves make another one?",
                "Yes.",
            )
    }
}
