package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.construction.PohEstateAgent

/**
 * Wiki "Cape of Accomplishment": any estate agent sells the Construction cape (Ryan 2026-12-06:
 * only Alwyn in Prifddinas did). Varrock's agent, through Talk-to and the dialogue options.
 */
@Execution(ExecutionMode.SAME_THREAD)
class EstateAgentCapeTest {
    @Test
    fun GameTestState.`the varrock estate agent sells the construction cape at 99`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, PohEstateAgent::class) {
                setLevel("construction", 99)
                give("coins", 99_000)
                npcOp(
                    "poh_estate_agent",
                    "Talk-to",
                    at = VARROCK_AGENT,
                    options = listOf("Can you sell me a Skillcape of Construction?", "Certainly, that sounds fair."),
                )
                expectCarrying("skillcape_construction")
                expectCarrying("skillcape_construction_hood")
                expectNotCarrying("coins")
            }
        )

    @Test
    fun GameTestState.`below 99 the varrock estate agent only talks about the cape`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, PohEstateAgent::class) {
                give("coins", 99_000)
                npcOp(
                    "poh_estate_agent",
                    "Talk-to",
                    at = VARROCK_AGENT,
                    options = listOf("Tell me about that skillcape you're wearing."),
                )
                expectNotCarrying("skillcape_construction")
                expectCarrying("coins")
            }
        )

    private companion object {
        /** estate_agent_npcs.toml 0_50_54_40_20. */
        val VARROCK_AGENT = org.rsmod.map.CoordGrid(3240, 3476, 0)
    }
}
