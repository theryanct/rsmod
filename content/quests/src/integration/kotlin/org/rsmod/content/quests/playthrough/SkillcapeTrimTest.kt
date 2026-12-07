package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.statAdvance
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.levelup.LevelUpScript
import org.rsmod.content.other.skillcapes.SkillcapeTrimScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.mining.scripts.Mining

/**
 * Wiki "Cape of Accomplishment": reaching a second 99 trims every owned skillcape (Ryan
 * 2026-12-06: his Prayer cape stayed untrimmed after 99 Construction). A real level-up: 99 Prayer
 * with Prayer capes carried and worn, then the xp that takes Mining to 99.
 */
@Execution(ExecutionMode.SAME_THREAD)
class SkillcapeTrimTest {
    @Test
    fun GameTestState.`a second 99 trims carried and worn skillcapes`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, Mining::class, LevelUpScript::class, SkillcapeTrimScript::class) {
                setLevel("prayer", 99)
                setLevel("mining", 98)
                give("skillcape_prayer")
                wear("skillcape_prayer")
                give("skillcape_prayer")
                give("skillcape_prayer_hood")
                server("mining 10 xp short of 99") { p -> p.statMap.setXP(stats.mining, XP_99 - 10) }
                // A direct xp drop through the real level-up path (a mining loop never settles).
                server("gain the last 20 mining xp") { p ->
                    p.statAdvance(stats.mining, 20.0, rate = 1.0, globalRate = 1.0)
                }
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
    }
}
