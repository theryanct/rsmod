package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.childrenofthesun.ChildrenOfTheSun

/**
 * Regression (Ryan, b-cots): the guards the quest wanted marked (1, 3, 4, 8) were not the ones
 * the client drew as bandits. At state 12 each `vmq1_guard_N` is 1 (Mark), so the client shows
 * multinpc child [1]; this asserts that child is `vmq1_guard_N_unmarked` and that exactly the
 * quest's BANDITS show a Wiki tell: an odd stance (not human_ready), no helmet, or no sword.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ChildrenOfTheSunGuardTellsTest {
    @Test
    fun GameTestState.`the marked bandits are the guards drawn with the tells`() = runBasicGameTest {
        val byName = cacheTypes.npcs.values.associateBy { it.internalName }
        val tells = HashMap<Int, String>()
        for (number in 1..10) {
            val base = checkNotNull(byName["vmq1_guard_$number"]) { "no vmq1_guard_$number" }
            val childId = base.multiNpc[UNMARKED].toInt()
            val child = checkNotNull(cacheTypes.npcs[childId]) { "guard $number: no child at $UNMARKED" }
            check(child.internalName == "vmq1_guard_${number}_unmarked") {
                "guard $number resolves to ${child.internalName} at vmq1_guard_$number=$UNMARKED"
            }
            val models = child.models.toSet()
            val tell =
                listOfNotNull(
                    "stance".takeIf { child.readyAnim != HUMAN_READY },
                    "no helmet".takeIf { HELMETS.none { it in models } },
                    "no sword".takeIf { SWORDS.none { it in models } },
                )
            if (tell.isNotEmpty()) tells[number] = tell.joinToString()
        }
        val expected = ChildrenOfTheSun.BANDITS.map { it + 1 }.toSet()
        check(tells.keys == expected) { "guards with a tell $tells, quest bandits $expected" }
    }

    private companion object {
        const val UNMARKED = 1
        /** seq human_ready: every plain guard's stance. */
        const val HUMAN_READY = 808
        /** The square guards' helmet models: male, female (decoded from the cache). */
        val HELMETS = listOf(25684, 395)
        /** Their sword models: male, female. */
        val SWORDS = listOf(518, 437)
    }
}
