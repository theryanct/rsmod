package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.prayer.scripts.AltarOffering
import org.rsmod.map.CoordGrid

/**
 * Prayer altars through the real action (bones used on the altar; skilling 2026-12-06). The
 * Wilderness Chaos Temple altar spares a bone half the time (Wiki "Pay-to-play Prayer training").
 */
@Execution(ExecutionMode.SAME_THREAD)
class PrayerAltarsTest {
    private fun GameTestState.run(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(playthrough(COOKS_ASSISTANT, CooksAssistant::class, AltarOffering::class, block = block))

    @Test
    fun GameTestState.`the wilderness chaos altar can spare the bone and still give xp`() = run {
        give("big_bones")
        var before = 0
        server("xp before") { before = it.statMap.getXP(stats.prayer) }
        // First offering spared (0), the second consumes it (1).
        pinRandom(0, 1)
        useOnLoc("big_bones", "chaosaltar", near = WILD_CHAOS_ALTAR, radius = 3)
        idle(10)
        expectNotCarrying("big_bones")
        var chaosXp = 0
        server("two offerings from one bone") { chaosXp = it.statMap.getXP(stats.prayer) - before }
        // A normal altar: one bone, one offering.
        give("big_bones")
        server("xp before (lumbridge)") { before = it.statMap.getXP(stats.prayer) }
        useOnLoc("big_bones", "altar", near = LUMBRIDGE_ALTAR, radius = 3)
        idle(6)
        expectNotCarrying("big_bones")
        server("chaos = 2x a normal altar") { p ->
            val normal = p.statMap.getXP(stats.prayer) - before
            // getXP drops a half xp (big bones give 52.5 at 1x: 105, then +52.5 reads 52), so 2 * normal may be 1 short.
            assertTrue(chaosXp - 2 * normal in 0..1, "the spared bone was offered again: chaos $chaosXp, normal $normal")
        }
    }

    private companion object {
        val WILD_CHAOS_ALTAR = CoordGrid(2947, 3820, 0)
        val LUMBRIDGE_ALTAR = CoordGrid(3243, 3207, 0)
    }
}
