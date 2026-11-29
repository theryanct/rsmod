package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.skippy.SkippyAndTheMogres
import org.rsmod.content.quests.skippy.SkippyAndTheMogres.Companion.SKIPPY_AND_THE_MOGRES

/**
 * Skippy and the Mogres (Wiki Quick guide): sober Skippy up with a bucket of water, give him
 * nettle tea, then a hangover cure. The world spawns the multinpc base (multi_skippy) south of
 * Port Sarim; the quest binds its four variants. Items are given (gathering isn't the point).
 */
@Execution(ExecutionMode.SAME_THREAD)
class SkippyPlaythroughTest {
    @Test
    fun GameTestState.`skippy and the mogres playthrough`() =
        runPlaythrough(
            playthrough(SKIPPY_AND_THE_MOGRES, SkippyAndTheMogres::class) {
                give("bucket_water")
                useOnNpc("bucket_water", "multi_skippy", at = SKIPPY)
                expectState(SkippyAndTheMogres.DAMP)
                expectCarrying("bucket_empty")
                give("bowl_nettletea")
                useOnNpc("bowl_nettletea", "multi_skippy", at = SKIPPY)
                expectState(SkippyAndTheMogres.HUNGOVER)
                expectCarrying("bowl_empty")
                give("hangover_cure")
                useOnNpc("hangover_cure", "multi_skippy", at = SKIPPY)
                expectComplete()
                expectNotCarrying("hangover_cure")
            }
        )

    /** The Sober-Up op (Wiki: "Sober-Up" with a bucket of water) and talking with the items. */
    @Test
    fun GameTestState.`skippy sober-up op then talk with the items`() =
        runPlaythrough(
            playthrough(SKIPPY_AND_THE_MOGRES, SkippyAndTheMogres::class) {
                npcOp("multi_skippy", "Sober-Up", at = SKIPPY)
                expectState(SkippyAndTheMogres.DRUNK)
                give("bucket_water")
                npcOp("multi_skippy", "Sober-Up", options = listOf("Throw the water!"), at = SKIPPY)
                expectState(SkippyAndTheMogres.DAMP)
                give("bowl_nettletea")
                talk("multi_skippy", at = SKIPPY)
                expectState(SkippyAndTheMogres.HUNGOVER)
                give("hangover_cure")
                talk("multi_skippy", at = SKIPPY)
                expectComplete()
            }
        )

    private companion object {
        val SKIPPY = coords("0_46_49_39_60")
    }
}
