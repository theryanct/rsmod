package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.mining.scripts.GemBag
import org.rsmod.content.skills.thieving.Thieving
import org.rsmod.map.CoordGrid

/**
 * Small skilling data fixes through the real actions (skilling 2026-12-06): the gem bag's ops, and
 * the Pollnivneach bandits' two Thieving levels (Wiki: bearded 45, no beard 55).
 */
@Execution(ExecutionMode.SAME_THREAD)
class SkillingDataFixesTest {
    private fun GameTestState.run(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, GemBag::class, Thieving::class, block = block)
        )

    @Test
    fun GameTestState.`the gem bag stores uncut gems and gives them back`() = run {
        give("gem_bag")
        give("uncut_sapphire", 3)
        give("uncut_diamond")
        heldOp("gem_bag", "Fill")
        expectNotCarrying("uncut_sapphire")
        expectNotCarrying("uncut_diamond")
        heldOp("gem_bag", "Open")
        expectCarrying("gem_bag_open")
        heldOp("gem_bag_open", "Empty")
        expectCarrying("uncut_sapphire", 3)
        expectCarrying("uncut_diamond")
    }

    @Test
    fun GameTestState.`a no-beard pollnivneach bandit needs thieving 55`() = run {
        setLevel("thieving", 54)
        var before = 0
        server("xp before") { before = it.statMap.getXP(stats.thieving) }
        npcOp("feud_arabian_guard1_1", "Pickpocket", at = NO_BEARD, expectDialogue = false)
        idle(4)
        server("no beard: refused at 54") { p ->
            assertEquals(before, p.statMap.getXP(stats.thieving), "no xp below 55")
        }
        // Bearded is level 45: at 54 the pick is allowed (a few tries ride out the stun odds).
        repeat(6) {
            npcOp("feud_arabian_guard2_1", "Pickpocket", at = BEARDED, expectDialogue = false)
            idle(10)
        }
        server("bearded: picked at 54") { p ->
            assertTrue(p.statMap.getXP(stats.thieving) > before, "bearded bandit pickpocketed")
        }
    }

    private companion object {
        /** North Pollnivneach's bandit spawns (`feud_arabian_guard_multi` / `feud_arabian_guard2_multi`). */
        val NO_BEARD = CoordGrid(3354, 2994, 0)
        val BEARDED = CoordGrid(3354, 2987, 0)
    }
}
