package org.rsmod.content.quests.playthrough

import java.lang.AssertionError
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState

/**
 * Order-independent dialogue (trust pyramid #5, 2026-12-10; the Fisher King class): where OSRS lets
 * a player do two talks in either order, ours must too. Each listed quest's enabled playthrough runs
 * plainly (recording the quest state before every step), then again with each pair of adjacent
 * Talk-to units swapped: two talks to different npcs, after the quest started, where the first
 * didn't move the quest state.
 * A unit is a talk plus the steps after it up to the next action; the swapped units' own Expect*
 * steps are dropped (they assert the old order), later ones stay, so the run still has to end where
 * the plain run did. A red means our quest only works in the order the test happens to use.
 *
 * A pair OSRS really orders is excluded in tools/quest-check/order_baseline.tsv with the Wiki line
 * quoted (quest, first npc>second npc, wiki). Only quests on the list run (Quest Helper never
 * marks "any order", so a generic sweep can't tell a bug from the Wiki's order): world/skilling add
 * the order-free quests they find.
 */
/* PlaythroughMode is global: nothing else may run alongside. */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class OrderTest {
    @Test fun GameTestState.`holy grail`() = permute(HolyGrailPlaythroughTest::class)

    private fun GameTestState.permute(type: KClass<*>) {
        val tests = enabledPlaythroughTests(type)
        check(tests.isNotEmpty()) { "${type.simpleName} has no enabled playthrough test" }
        val failures = ArrayList<String>()
        val plainFailed = ArrayList<String>()
        var swapsTried = 0
        for (test in tests) {
            PlaythroughMode.reset()
            val states = ArrayList<Int>()
            PlaythroughMode.recordStates = states
            val steps =
                try {
                    invokePlaythroughTest(test)
                    PlaythroughMode.recordedSteps ?: error("the plain run recorded no steps")
                } catch (e: Throwable) {
                    plainFailed += test.name
                    PlaythroughMode.reset()
                    continue
                }
            val quest = questName(type)
            val (permuted, swaps) = swapTalks(steps, states, excluded(quest))
            PlaythroughMode.reset()
            if (swaps.isEmpty()) continue
            swapsTried += swaps.size
            PlaythroughMode.stepsOverride = permuted
            try {
                invokePlaythroughTest(test)
            } catch (e: Throwable) {
                val log = PlaythroughMode.lines.takeLast(LOG_LINES).joinToString(" | ")
                failures += "[${test.name}] swapped ${swaps.joinToString()}: ${e.message}; log: $log"
            } finally {
                PlaythroughMode.reset()
            }
        }
        println("ORDER-EVIDENCE\t${type.simpleName}\tswaps=$swapsTried\tfailed=${failures.size}")
        if (failures.isNotEmpty() || swapsTried == 0) {
            throw AssertionError(
                "${type.simpleName}: ${failures.size} permuted run(s) failed, $swapsTried swap(s) tried " +
                    "(0 = nothing to permute: take the quest off the list); plain runs failing (not checked): " +
                    "$plainFailed\n" + failures.joinToString("\n")
            )
        }
    }

    internal companion object {
        const val LOG_LINES = 60
        const val BASELINE = "tools/quest-check/order_baseline.tsv"

        private fun questName(type: KClass<*>): String = type.simpleName.orEmpty().removeSuffix("PlaythroughTest")

        /** `first>second` npc pairs OSRS orders for [quest] (Wiki line quoted in the file). */
        private fun excluded(quest: String): Set<String> {
            val root =
                generateSequence(java.io.File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                    .firstOrNull { java.io.File(it, "content/quests").isDirectory }
            return java.io.File(root ?: java.io.File("."), BASELINE)
                .takeIf { it.isFile }?.readLines().orEmpty()
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .map { it.split('\t') }
                .filter { it.size >= 3 && it[0] == quest && it[2].isNotBlank() }
                .map { it[1] }
                .toSet()
        }

        private fun isAction(step: PlaythroughStep): Boolean =
            step !is PlaythroughStep.ExpectState && step !is PlaythroughStep.ExpectComplete &&
                step !is PlaythroughStep.ExpectStarted && step !is PlaythroughStep.ExpectCarrying &&
                step !is PlaythroughStep.ExpectNotCarrying && step !is PlaythroughStep.ExpectVarbit &&
                step !is PlaythroughStep.ExpectHeard && step !is PlaythroughStep.ExpectMessage &&
                step !is PlaythroughStep.ExpectNpc && step !is PlaythroughStep.TimedRun &&
                step !is PlaythroughStep.WorldNpc && step !is PlaythroughStep.PreloadZone &&
                step !is PlaythroughStep.Snapshot && step !is PlaythroughStep.ExpectLevel

        private fun isExpect(step: PlaythroughStep): Boolean = step::class.simpleName.orEmpty().startsWith("Expect")

        private fun talkNpc(step: PlaythroughStep): String? =
            (step as? PlaythroughStep.NpcOp)?.takeIf { it.op.equals("Talk-to", ignoreCase = true) }?.npc

        /**
         * Units (an action + the non-actions after it, with their first step index), then every
         * non-overlapping adjacent pair of Talk-to units to different npcs whose first talk left the
         * quest state as it was ([states] = state before each step) swapped, their Expect* dropped.
         */
        internal fun swapTalks(
            steps: List<PlaythroughStep>,
            states: List<Int>,
            excluded: Set<String>,
        ): Pair<List<PlaythroughStep>, List<String>> {
            val units = ArrayList<Pair<Int, MutableList<PlaythroughStep>>>()
            for ((i, step) in steps.withIndex()) {
                if (isAction(step) || units.isEmpty()) units += i to mutableListOf(step) else units.last().second += step
            }
            val out = ArrayList<PlaythroughStep>()
            val swaps = ArrayList<String>()
            var k = 0
            while (k < units.size) {
                val a = units[k]
                val b = units.getOrNull(k + 1)
                val na = talkNpc(a.second.first())
                val nb = b?.let { talkNpc(it.second.first()) }
                val sa = states.getOrNull(a.first)
                // Only once the quest has started: steps before that are prerequisite quests (HG's
                // Merlin's Crystal talks, whose order OSRS does fix) at state 0.
                val sameState = b != null && sa != null && sa > 0 && sa == states.getOrNull(b.first)
                if (na != null && nb != null && na != nb && sameState && "$na>$nb" !in excluded) {
                    out += b!!.second.filterNot(::isExpect)
                    out += a.second.filterNot(::isExpect)
                    swaps += "$na<->$nb"
                    k += 2
                } else {
                    out += a.second
                    k += 1
                }
            }
            return out to swaps
        }
    }
}
