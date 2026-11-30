package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.player.interact.NpcInteractions
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.blocks.QuestDrops
import org.rsmod.content.quests.framework.blocks.QuestDropsScript
import org.rsmod.content.quests.whatliesbelow.WhatLiesBelow
import org.rsmod.content.quests.whatliesbelow.WhatLiesBelow.Companion.WHAT_LIES_BELOW

/**
 * QUEST BLOCK 6a (QuestDrops). Example migration: What Lies Below's outlaws, who drop one of
 * Rat's five papers for the killer while the quest needs them.
 */
@Execution(ExecutionMode.SAME_THREAD)
class QuestDropsBlockTest {
    class Deps @Inject constructor(val drops: QuestDrops, val npcInteractions: NpcInteractions)

    /**
     * world review: a rule on the multinpc CHILD the killer sees fires when the spawned BASE dies
     * (NpcKilledEvent carries the base). Real cache multinpc, real resolve.
     */
    @Test
    fun GameTestState.`a rule on the visible multinpc child fires for the base's kill`() {
        resetQuestTalk()
        runInjectedGameTest(Deps::class, null, QuestDropsScript::class) { deps ->
            val base =
                npcTypes.values.firstOrNull {
                    deps.npcInteractions.multiNpc(it, player.vars) != null
                }
            assertNotNull(base, "no multinpc in the cache")
            val child = deps.npcInteractions.multiNpc(base!!, player.vars)!!
            val npc = spawnNpc(player.coords.translateX(2), base)
            assertTrue(child.id in deps.drops.candidateIds(npc, player), "child not a candidate")
            var checked = 0
            deps.drops.register(child, objTypes.values.first(), eligible = { checked++; false })
            eventBus.publish(NpcKilledEvent(npc, player))
            assertEquals(1, checked, "the child's rule ran once for the base's kill")
        }
    }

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
