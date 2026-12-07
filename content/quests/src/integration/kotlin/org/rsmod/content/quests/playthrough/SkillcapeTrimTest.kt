package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.levelup.LevelUpScript
import org.rsmod.content.other.skillcapes.SkillcapeTrimScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.mining.scripts.Mining
import org.rsmod.map.CoordGrid

/**
 * Wiki "Cape of Accomplishment": reaching a second 99 trims every owned skillcape (Ryan
 * 2026-12-06: his Prayer cape stayed untrimmed after 99 Construction). A real level-up: 99 Prayer
 * with Prayer capes carried and worn, then the coal that takes Mining to 99.
 */
@Execution(ExecutionMode.SAME_THREAD)
class SkillcapeTrimTest {
    @Test
    fun GameTestState.`a second 99 trims carried and worn skillcapes`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, Mining::class, LevelUpScript::class, SkillcapeTrimScript::class) {
                setLevel("prayer", 99)
                setLevel("mining", 98)
                give("bronze_pickaxe")
                give("skillcape_prayer")
                wear("skillcape_prayer")
                give("skillcape_prayer")
                give("skillcape_prayer_hood")
                server("mining 10 xp short of 99") { p ->
                    p.setFeature(Feature.NotedGathering, false)
                    // One ore then stop: auto-resume would keep mining and the step never settles.
                    p.setFeature(Feature.AutoResumeGathering, false)
                    p.statMap.setXP(stats.mining, XP_99 - 10)
                }
                standAt(RELLEKKA_COAL.translate(-1, 0), teleport = true)
                locOp("coalrock1", "Mine", near = RELLEKKA_COAL, radius = 1)
                idle(60)
                expectCarrying("skillcape_prayer_trimmed")
                expectNotCarrying("skillcape_prayer")
                expectCarrying("skillcape_prayer_hood")
                server("the worn cape is trimmed") { p ->
                    assertEquals(PlaythroughNames.obj("skillcape_prayer_trimmed"), p.worn[CAPE_SLOT]?.id)
                }
            }
        )

    private companion object {
        const val XP_99 = 13_034_431
        const val CAPE_SLOT = 1
        /** Cache map: coalrock1 in the Rellekka mine. */
        val RELLEKKA_COAL = CoordGrid(2680, 3706, 0)
    }
}
