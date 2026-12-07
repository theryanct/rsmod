package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.fletching.Fletching

/**
 * Javelins (Wiki "Bronze javelin" / "Steel javelin" Recipe templates): javelin heads on javelin
 * shafts make a set of 15 through the skillmulti box. Bronze needs Fletching 3 for 15 xp a set,
 * steel 32 for 75; below the level the box greys the product and nothing is made.
 */
@Execution(ExecutionMode.SAME_THREAD)
class JavelinFletchingTest {
    private fun GameTestState.run(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(playthrough(COOKS_ASSISTANT, CooksAssistant::class, Fletching::class, block = block))

    @Test
    fun GameTestState.`javelin heads on shafts make a set of fifteen`() = run {
        setLevel("fletching", 32)
        give("javelin_shaft", 15)
        give("steel_javelin_head", 15)
        var before = 0
        server("xp before") { before = it.statMap.getFineXP(stats.fletching) }
        useOnHeld("javelin_shaft", "steel_javelin_head", expectDialogue = true)
        idle(4)
        expectCarrying("steel_javelin", 15)
        expectNotCarrying("steel_javelin_head")
        expectNotCarrying("javelin_shaft")
        server("75 xp") { assertEquals(750, it.statMap.getFineXP(stats.fletching) - before) }
    }

    @Test
    fun GameTestState.`steel javelins need fletching 32`() = run {
        setLevel("fletching", 31)
        give("javelin_shaft", 15)
        give("steel_javelin_head", 15)
        useOnHeld("javelin_shaft", "steel_javelin_head", expectDialogue = true)
        idle(4)
        expectNotCarrying("steel_javelin")
        expectCarrying("steel_javelin_head", 15)
    }
}
