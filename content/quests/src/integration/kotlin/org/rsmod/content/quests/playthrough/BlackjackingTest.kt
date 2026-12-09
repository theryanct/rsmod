package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.features.setThievingSuccessTenths
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.thefeud.TheFeud.Companion.THE_FEUD
import org.rsmod.content.skills.thieving.Thieving
import org.rsmod.map.CoordGrid

/**
 * Blackjacking through the real ops (skilling 2026-12-06; Wiki "Blackjack"): after The Feud,
 * Pollnivneach's bearded bandit shows Knock-Out; a knocked-out bandit gives two pickpockets that
 * can't fail.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BlackjackingTest {
    @Test
    fun GameTestState.`a knocked-out bandit gives two guaranteed pickpockets`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, Thieving::class) {
                completeOtherQuest(THE_FEUD)
                // The post-quest forms (Pickpocket / Lure / Knock-Out): feud_npc_multi 2.
                setVarbit("feud_npc_multi", 2)
                setLevel("thieving", 99)
                give("blackjack_oak")
                wear("blackjack_oak")
                server("no auto-repeat; the knock-out can't fail") { p ->
                    p.setFeature(Feature.AutoRepeatThieving, false)
                    p.setThievingSuccessTenths(Int.MAX_VALUE)
                }
                npcOp("feud_arabian_guard2_2", "Knock-Out", at = BEARDED, expectDialogue = false)
                // From here a normal pick almost always fails (0.1x): only the two free picks land.
                server("ordinary picks at 0.1x") { p -> p.setThievingSuccessTenths(1) }
                npcOp("feud_arabian_guard2_2", "Pickpocket", at = BEARDED, expectDialogue = false)
                npcOp("feud_arabian_guard2_2", "Pickpocket", at = BEARDED, expectDialogue = false)
                // Two picks: a coin pouch each (Wiki: bearded bandits' pouch, 40 coins).
                expectCarrying("pickpocket_coin_pouch_bandit2", 2)
            }
        )

    private companion object {
        /** The bearded bandits' spawn (`feud_arabian_guard2_multi`). */
        val BEARDED = CoordGrid(3354, 2987, 0)
    }
}
