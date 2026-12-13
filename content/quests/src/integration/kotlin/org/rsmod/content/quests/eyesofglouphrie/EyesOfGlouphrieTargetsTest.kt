package org.rsmod.content.quests.eyesofglouphrie

import org.junit.jupiter.api.Test
import org.rsmod.api.random.DefaultGameRandom
import org.rsmod.api.testing.GameTestState

/**
 * The machine's four targets fit their 6-bit varbits (eyeglo_coin_value_1..4). The 2-disc sum used
 * to be written unchecked and could reach 65 (VarBitOverflowException in the playthrough, 12-08).
 */
class EyesOfGlouphrieTargetsTest {
    @Test
    fun GameTestState.`every target fits 6 bits over many seeds`() =
        runGameTest(EyesOfGlouphrie::class) {
            // The unchecked 2-disc sum does exceed 63 for some seed: the case this guards.
            val values = EyesOfGlouphrie.OBTAINABLE.map { it.value }
            check(values.sorted().takeLast(2).sum() > 63) { "no 2-disc sum over 63: test is moot" }
            for (seed in 0 until 5000) {
                val targets = EyesOfGlouphrie.rollTargetValues(DefaultGameRandom(seed.toLong()))
                check(targets.size == 4) { "seed $seed: ${targets.toList()}" }
                check(targets.all { it in 1..63 }) { "seed $seed: ${targets.toList()}" }
            }
        }
}
