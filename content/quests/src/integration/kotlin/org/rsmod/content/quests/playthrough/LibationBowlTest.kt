package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.prayer.scripts.LibationBowl
import org.rsmod.map.CoordGrid

/**
 * Varlamore's bone shards through the real actions (skilling 2026-12-06): bless at the exposed
 * altar, chisel into shards, fill the libation bowl, sacrifice (Wiki "Libation bowl").
 */
@Execution(ExecutionMode.SAME_THREAD)
class LibationBowlTest {
    @Test
    fun GameTestState.`bless, chisel, fill and sacrifice`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, LibationBowl::class) {
                setLevel("prayer", 70)
                give("big_bones", 2)
                give("jug_wine")
                give("chisel")
                locOp("varlamore_prayer_activity_altar", "Bless", near = EXPOSED_ALTAR, radius = 5)
                expectCarrying("blessed_big_bones", 2)
                expectCarrying("jug_wine_blessed")
                useOnHeld("chisel", "blessed_big_bones")
                idle(10)
                // Wiki "Blessed bone shards": 12 shards per blessed big bone.
                expectCarrying("blessed_bone_shard", 24)
                locOp("varlamore_libation_bowl", "Fill", near = BOWL, radius = 3)
                expectCarrying("jug_empty")
                expectVarbit("varlamore_prayer_winequant", 400)
                var xpBefore = 0
                var prayerBefore = 0
                server("before") { p ->
                    xpBefore = p.statMap.getXP(stats.prayer)
                    prayerBefore = p.statMap.getCurrentLevel(stats.prayer).toInt()
                }
                locOp("varlamore_libation_bowl", "Sacrifice", near = BOWL, radius = 3)
                idle(6)
                expectNotCarrying("blessed_bone_shard")
                expectVarbit("varlamore_prayer_winequant", 376)
                server("24 shards x 5 xp; 2 prayer points") { p ->
                    assertTrue(p.statMap.getXP(stats.prayer) > xpBefore, "prayer xp gained")
                    assertEquals(prayerBefore - 2, p.statMap.getCurrentLevel(stats.prayer).toInt(), "prayer drained 2")
                }
            }
        )

    private companion object {
        /** Ralos' Rise summit (the altar's 6x6 base at 1433,3142, plane 1). */
        val EXPOSED_ALTAR = CoordGrid(1435, 3144, 1)
        /** The Teomat's northern building. */
        val BOWL = CoordGrid(1457, 3187, 0)
    }
}
