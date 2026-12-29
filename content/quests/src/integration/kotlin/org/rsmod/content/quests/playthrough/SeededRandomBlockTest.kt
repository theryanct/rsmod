package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.random.GameRandom
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope

/**
 * GameTestScope.VariableGameRandom.seeded (r69 full run 52454336640: a real fight's rolls depended on the tests run before
 * it in the same process): a block on a given seed draws the same values every time, and after the block, even one that
 * threw, the stream it replaced goes on where it was, its draw count with it.
 */
@Execution(ExecutionMode.SAME_THREAD)
class SeededRandomBlockTest {
    class Deps @Inject constructor(val random: GameRandom, val variable: GameTestScope.VariableGameRandom)

    @Test
    fun GameTestState.`the same seed draws the same values`() =
        runInjectedGameTest(Deps::class, null) { deps ->
            val a = deps.variable.seeded(STEP, TICKER) { draws(deps, 8) }
            val b = deps.variable.seeded(STEP, TICKER) { draws(deps, 8) }
            assertEquals(a, b, "two blocks on one seed")
            val other = deps.variable.seeded(STEP + 1, TICKER) { draws(deps, 8) }
            check(other != a) { "another seed drew the same: $other" }
        }

    @Test
    fun GameTestState.`after the block the old stream goes on where it was, also after an exception`() =
        runInjectedGameTest(Deps::class, null) { deps ->
            // A clean stream's first six values, and the same stream with a block in the middle (one that returns, one
            // that throws): the three after each block are the clean stream's fourth to sixth.
            val clean = deps.variable.seeded(OUTER, OUTER) { draws(deps, 6) }
            val returned =
                deps.variable.seeded(OUTER, OUTER) {
                    val first = draws(deps, 3)
                    val before = deps.variable.stepDraws
                    deps.variable.seeded(STEP, TICKER) { draws(deps, 5) }
                    assertEquals(before, deps.variable.stepDraws, "the draw count after the block")
                    first + draws(deps, 3)
                }
            assertEquals(clean, returned, "after a block that returned")
            val threw =
                deps.variable.seeded(OUTER, OUTER) {
                    val first = draws(deps, 3)
                    val before = deps.variable.stepDraws
                    val failure = runCatching { deps.variable.seeded(STEP, TICKER) { draws(deps, 5); error("thrown") } }
                    check(failure.isFailure) { "the block didn't throw" }
                    assertEquals(before, deps.variable.stepDraws, "the draw count after the block that threw")
                    first + draws(deps, 3)
                }
            assertEquals(clean, threw, "after a block that threw")
        }

    private fun draws(deps: Deps, count: Int): List<Int> = List(count) { deps.random.of(1_000_000) }

    private companion object {
        const val STEP = 1101L
        const val TICKER = 1102L
        const val OUTER = 77L
    }
}
