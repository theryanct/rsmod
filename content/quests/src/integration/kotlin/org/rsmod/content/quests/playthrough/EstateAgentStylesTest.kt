package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.construction.PohEstateAgent
import org.rsmod.content.skills.construction.PohHouse

/**
 * The seven house styles added 12-13, unlocked by default (Ryan 12-13: no event or blueprints),
 * bought from Varrock's estate agent through "Can you redecorate my house please?" at their Wiki
 * level and cost (Wiki "Template:Table/POH redecoration" and each style's page): with exactly the
 * level and the coins, the house takes the style and the coins are gone; one level below (Canifis
 * 60, Civitas 70) the agent refuses and keeps the coins.
 */
@Execution(ExecutionMode.SAME_THREAD)
class EstateAgentStylesTest {
    @Test
    fun GameTestState.`the estate agent sells each added style at its wiki level and cost`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, PohEstateAgent::class) {
                for ((label, level, cost) in WIKI) {
                    if (cost > 0) give("coins", cost)
                    if (level > 1) {
                        setLevel("construction", level - 1)
                        redecorate(label)
                        server("$label refused below level $level") { player ->
                            check(PohHouse.style(player).label != label) { "$label bought at level ${level - 1}" }
                        }
                        expectCarrying("coins", cost)
                    }
                    setLevel("construction", level)
                    redecorate(label)
                    server("$label bought at level $level for $cost coins") { player ->
                        val style = PohHouse.style(player)
                        check(style.label == label) { "house style ${style.label}, wanted $label" }
                        check(style.level == level && style.cost == cost) {
                            "$label: level ${style.level} cost ${style.cost}, Wiki $level / $cost"
                        }
                    }
                    expectNotCarrying("coins")
                }
            }
        )

    private fun PlaythroughBuilder.redecorate(label: String) =
        npcOp(
            "poh_estate_agent",
            "Talk-to",
            at = VARROCK_AGENT,
            options = listOf("Can you redecorate my house please?", label),
        )

    private companion object {
        /** estate_agent_npcs.toml 0_50_54_40_20. */
        val VARROCK_AGENT = org.rsmod.map.CoordGrid(3240, 3476, 0)

        /**
         * Wiki "Template:Table/POH redecoration": style, Construction level, coins ("None" = 0).
         * Cosy cabin is the cache's xmas2020 set, Wilderness theme its deadman set.
         */
        val WIKI =
            listOf(
                Triple("Deathly mansion", 1, 35_000),
                Triple("Twisted theme", 1, 0),
                Triple("Hosidius house", 1, 5_000),
                Triple("Cosy cabin", 1, 35_000),
                Triple("Wilderness theme", 1, 0),
                Triple("Canifis", 60, 10_000),
                Triple("Civitas", 70, 35_000),
            )
    }
}
