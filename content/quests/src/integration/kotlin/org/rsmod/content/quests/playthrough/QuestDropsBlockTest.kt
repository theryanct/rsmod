package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.blocks.QuestDropsScript
import org.rsmod.content.quests.whatliesbelow.WhatLiesBelow
import org.rsmod.content.quests.whatliesbelow.WhatLiesBelow.Companion.WHAT_LIES_BELOW

/**
 * QUEST BLOCK 6a (QuestDrops). Example migration: What Lies Below's outlaws, who drop one of
 * Rat's five papers for the killer while the quest needs them.
 */
@Execution(ExecutionMode.SAME_THREAD)
class QuestDropsBlockTest {
    @Test
    fun GameTestState.`an outlaw drops a paper for the killer while the quest needs it`() =
        runPlaythrough(
            playthrough(WHAT_LIES_BELOW, WhatLiesBelow::class, QuestDropsScript::class) {
                forceState(WhatLiesBelow.STARTED)
                npcKilled("surok_outlaw1", at = OUTLAW)
                pickUp("surok_paper", near = OUTLAW)
                expectCarrying("surok_paper")
            }
        )

    @Test
    fun GameTestState.`before the quest an outlaw drops no paper`() =
        runPlaythrough(
            playthrough(WHAT_LIES_BELOW, WhatLiesBelow::class, QuestDropsScript::class) {
                npcKilled("surok_outlaw1", at = OUTLAW)
                expectNotCarrying("surok_paper")
            }
        )

    private companion object {
        val OUTLAW = coords("0_48_54_44_17")
    }
}
