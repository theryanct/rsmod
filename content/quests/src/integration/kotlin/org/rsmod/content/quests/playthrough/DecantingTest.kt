package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.herblore.Decanting
import org.rsmod.map.CoordGrid

/**
 * Decanting (Wiki "Bob Barter (herbs)", "Decanting"): Bob pools every dose of a potion family and
 * refills it into the chosen dose, handing spare vials back; Zahur does the same and sells a
 * missing vial for 5 coins.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DecantingTest {
    private fun GameTestState.run(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(playthrough(COOKS_ASSISTANT, CooksAssistant::class, Decanting::class, block = block))

    @Test
    fun GameTestState.`bob decants into four doses and returns the spare vials`() = run {
        // 3 + 1 + 2 + 2 = 8 doses of attack potion: two 4-dose potions and two empty vials.
        give("3dose1attack")
        give("1dose1attack")
        give("2dose1attack", 2)
        npcOp("ge_expert_herbs", "Decant", options = listOf("4-dose potions"), at = BOB)
        expectCarrying("4dose1attack", 2)
        expectCarrying("vial_empty", 2)
        expectNotCarrying("3dose1attack")
        expectNotCarrying("2dose1attack")
        expectNotCarrying("1dose1attack")
    }

    @Test
    fun GameTestState.`bob's talk-to leads to decanting`() = run {
        // Two 2-dose potions need a second vial: the player brings one.
        give("4dose1attack")
        give("vial_empty")
        npcOp(
            "ge_expert_herbs",
            "Talk-to",
            options = listOf("Can you decant things for me?", "2-dose potions"),
            at = BOB,
        )
        expectCarrying("2dose1attack", 2)
        expectNotCarrying("4dose1attack")
        expectNotCarrying("vial_empty")
    }

    @Test
    fun GameTestState.`zahur sells a missing vial for five coins`() = run {
        // One 4-dose potion into 1-dose: four potions need three more vials (15 coins).
        give("4dose1attack")
        give("coins", 20)
        npcOp("elid_herbalist", "Decant", options = listOf("1-dose potions"), at = ZAHUR)
        expectCarrying("1dose1attack", 4)
        expectCarrying("coins", 5)
    }

    private companion object {
        val BOB = CoordGrid(3155, 3480, 0)
        val ZAHUR = CoordGrid(3425, 2908, 0)
    }
}
