package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.tearsofguthix.TearsOfGuthix
import org.rsmod.content.quests.tearsofguthix.TearsOfGuthix.Companion.TEARS_OF_GUTHIX

/**
 * Tears of Guthix, one step per OSRS Wiki Quick guide step. Juna is a loc (the map holds the
 * `tog_juna` multiloc; `tog_juna_1op` is its variant while the quest is unstarted or running).
 *
 * Not driven: the way in (the Lumbridge Swamp Caves transports; the runner teleports next to each
 * target), the oil still (the lantern is given already filled) and mining's own roll (the quest's
 * magic rocks always give a stone).
 */
@Execution(ExecutionMode.SAME_THREAD)
class TearsOfGuthixPlaythroughTest {
    @Test
    fun GameTestState.`tears of guthix playthrough`() =
        runPlaythrough(
            playthrough(TEARS_OF_GUTHIX, TearsOfGuthix::class) {
                // Requirements: 43 quest points, 49 Firemaking, 20 Crafting, 20 Mining.
                setQuestPoints(43)
                setLevel("firemaking", 49)
                setLevel("crafting", 20)
                setLevel("mining", 20)
                // Getting started: tell Juna a story.
                locOp(
                    "tog_juna_1op",
                    "Talk-to",
                    near = JUNA,
                    radius = 6,
                    options = listOf("Okay...", "Yes."),
                    expectDialogue = true,
                )
                expectState(1)
                // The bowl of stone: a cut sapphire in the bullseye lantern (its lens comes out).
                give("sapphire")
                give("bullseye_lantern_unlit")
                useOnHeld("sapphire", "bullseye_lantern_unlit")
                expectCarrying("tog_sapphire_lantern_unlit")
                expectCarrying("bullseye_lantern_lens")
                expectNotCarrying("sapphire")
                // Light the sapphire lantern with a tinderbox.
                give("tinderbox")
                useOnHeld("tinderbox", "tog_sapphire_lantern_unlit")
                expectCarrying("tog_sapphire_lantern_lit")
                // A light creature carries you over the chasm to the magic rocks.
                npcOp("tog_light_creature", "Attract", at = LIGHT_CREATURE, expectDialogue = false)
                expectLevel(2)
                // Mine a rock and chisel it into a stone bowl.
                give("bronze_pickaxe")
                locOp("tog_blue_stone_rocks1", "Mine", near = MAGIC_ROCKS, radius = 4)
                expectCarrying("tog_stone")
                give("chisel")
                useOnHeld("chisel", "tog_stone")
                expectCarrying("tog_bowl")
                expectNotCarrying("tog_stone")
                // Back to Juna with the bowl.
                locOp("tog_juna_1op", "Talk-to", near = JUNA, radius = 6, expectDialogue = true)
                expectNotCarrying("tog_bowl")
                expectComplete()
            }
        )

    /** Turning Juna's start prompt down leaves the quest unstarted. */
    @Test
    fun GameTestState.`tears of guthix declined start`() =
        runPlaythrough(
            playthrough(TEARS_OF_GUTHIX, TearsOfGuthix::class) {
                setQuestPoints(43) // the start requirement: Juna only asks with 43 quest points
                locOp(
                    "tog_juna_1op",
                    "Talk-to",
                    near = JUNA,
                    radius = 6,
                    options = listOf("Okay...", "No."),
                    expectDialogue = true,
                )
                expectState(0)
            }
        )

    private companion object {
        /** Juna (map loc `tog_juna`, 3252,9516 level 2). */
        val JUNA = coords("2_50_148_52_44")
        /** The first quest spawn over the chasm (QuestNpcSpawns: 3227,9524 level 2). */
        val LIGHT_CREATURE = coords("2_50_148_27_52")
        /** The magic rocks south of the chasm (3227,9495 level 2). */
        val MAGIC_ROCKS = coords("2_50_148_27_23")
    }
}
