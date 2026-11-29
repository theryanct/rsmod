package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.lostlover.LostLover

/**
 * Lost Lover (miniquest), from the OSRS Wiki page's walkthrough (it has no Quick guide): talk to
 * Fabia by the magic trees, then Xilo by the river to the north, who leaves to join her; the
 * reunited pair thank you. The miniquest has no QuestDef (no quest-list row), so its state is the
 * second lover's varbit (`tlati_lost_lover_xilo` / `_fabia`: 0 not met, 1 met, 2 departed).
 *
 * Fabia and Xilo spawn as their multinpc bases; Talk-to is on the shared `_vis` children.
 */
@Execution(ExecutionMode.SAME_THREAD)
class LostLoverPlaythroughTest {
    @Test
    fun GameTestState.`lost lover playthrough`() =
        runPlaythrough(
            playthrough(miniquest("Lost Lover", "tlati_lost_lover_xilo", 2), LostLover::class) {
                // Walkthrough 1: Fabia waits by the magic trees west of Kastori.
                talk("tlati_lost_lover_fabia", at = FABIA)
                expectVarbit("tlati_lost_lover_fabia", 1)
                expectState(0)
                // Walkthrough 2: Xilo by the river; told about Fabia, she leaves to join her.
                talk("tlati_lost_lover_xilo", at = XILO)
                expectVarbit("tlati_lost_lover_fabia", 1)
                expectComplete()
                // Walkthrough 3: the pair, now together by the magic trees.
                talk("tlati_lost_lover_xilo_united", at = XILO_UNITED)
                expectComplete()
            }
        )

    /** Xilo first: she waits; Fabia is the one who leaves. */
    @Test
    fun GameTestState.`lost lover xilo first`() =
        runPlaythrough(
            playthrough(miniquest("Lost Lover", "tlati_lost_lover_fabia", 2), LostLover::class) {
                talk("tlati_lost_lover_xilo", at = XILO)
                expectVarbit("tlati_lost_lover_xilo", 1)
                expectState(0)
                talk("tlati_lost_lover_fabia", at = FABIA)
                expectVarbit("tlati_lost_lover_xilo", 1)
                expectComplete()
                talk("tlati_lost_lover_fabia_united", at = FABIA_UNITED)
                expectComplete()
            }
        )

    private companion object {
        val FABIA = coords("0_20_47_49_16")
        val XILO_UNITED = coords("0_20_47_50_16")
        val XILO = coords("0_20_48_5_34")
        val FABIA_UNITED = coords("0_20_48_6_34")
    }
}
