package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.barcrawl.Barcrawl.Companion.BARCRAWL
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.horrorfromthedeep.HorrorFromTheDeep
import org.rsmod.content.quests.horrorfromthedeep.HorrorFromTheDeep.Companion.HORROR_FROM_THE_DEEP

/**
 * Horror from the Deep's plain finish: killing the mother dagannoth (her death chat read through)
 * completes the quest on its own. The playthrough talks to Jossik in the library right after the
 * kill, so a closed death chat (state 9) still completes there; this keeps the kill-only path
 * proven. It lives outside HorrorFromTheDeepPlaythroughTest so the closed-chat sweep, which runs
 * that class's tests, doesn't replay it: a kill can't be redone.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class HorrorFromTheDeepMotherTest {
    @Test
    fun GameTestState.`horror from the deep completes on the mother's kill`() =
        runPlaythrough(
            playthrough(HORROR_FROM_THE_DEEP, HorrorFromTheDeep::class, TempSpawnsScript::class) {
                with(HorrorFromTheDeepPlaythroughTest) { toMother() }
                // The runner has logged the player out and in, which takes her away: Jossik brings her back.
                talk("horror_lighthousekeeeper_injured", at = HorrorFromTheDeepPlaythroughTest.JOSSIK_CAVE)
                npcKilled("horror_dagganoth_air", at = HorrorFromTheDeepPlaythroughTest.MONSTER, scripted = true)
                expectComplete()
                expectCarrying("horror_casket")
            }
        )
}
