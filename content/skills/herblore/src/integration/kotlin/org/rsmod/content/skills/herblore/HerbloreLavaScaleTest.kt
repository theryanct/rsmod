package org.rsmod.content.skills.herblore

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.interact.HeldUInteractions
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid

/**
 * Lava scale auto-crushing (Wiki "Lava scale shard"): a walk click stops it (weak delay, as the
 * other make-X loops), and the Hard Wilderness Diary gives 50% more shards, rounded down.
 */
@Execution(ExecutionMode.SAME_THREAD)
class HerbloreLavaScaleTest {
    class Deps @Inject constructor(val heldU: HeldUInteractions, val diaries: AchievementDiaries)

    @Test
    fun GameTestState.`walking away stops crushing lava scales`() =
        runInjectedGameTest(Deps::class, null, Herblore::class) { deps ->
            player.teleport(SQUARE)
            val pestle = firstObjType { it.internalName == "pestle_and_mortar" }
            val scale = firstObjType { it.internalName == "lava_scale" }
            player.clearInv()
            player.inv[0] = InvObj(pestle)
            repeat(SCALES) { player.inv[1 + it] = InvObj(scale) }

            player.withProtectedAccess { deps.heldU.interact(this, player.inv, pestle, 0, scale, 1) }
            // Right after a crush: under a delay() loop the player would be delayed here.
            advanceUntil({ player.count(scale) < SCALES }, timeoutTicks = 20)
            val left = player.count(scale)
            assertTrue(left in 1 until SCALES, "expected a partial run, $left scales left")

            val start = player.coords
            player.moveGameClick(start.translateX(-4))
            advance(ticks = 12)
            assertNotEquals(start, player.coords, "the walk click was dropped")
            assertEquals(left, player.count(scale), "crushing kept consuming scales after the walk")
        }

    @Test
    fun GameTestState.`the hard wilderness diary turns 6 shards into 9`() =
        runInjectedGameTest(Deps::class, null, Herblore::class) { deps ->
            player.teleport(SQUARE)
            for (task in DiaryTask.of(DiaryRegion.Wilderness, DiaryTier.Hard)) deps.diaries.complete(player, task)
            assertTrue(deps.diaries.tierComplete(player, DiaryRegion.Wilderness, DiaryTier.Hard))
            val pestle = firstObjType { it.internalName == "pestle_and_mortar" }
            val scale = firstObjType { it.internalName == "lava_scale" }
            val shard = firstObjType { it.internalName == "lava_shard" }
            player.clearInv()
            player.inv[0] = InvObj(pestle)
            player.inv[1] = InvObj(scale)
            player.stats[stats.herblore] = 99
            // Level 99: all three rolls' rates are above 0, so a 0.0 roll hits each: 6, x1.5 = 9.
            repeat(3) { random.then = 0 }

            player.withProtectedAccess { deps.heldU.interact(this, player.inv, pestle, 0, scale, 1) }
            advanceUntil({ player.count(scale) == 0 }, timeoutTicks = 10)
            assertEquals(9, player.count(shard), "shards from one scale with the diary")
        }

    private companion object {
        const val SCALES = 5

        /** An empty map square, so no real collision is in the way. */
        val SQUARE = CoordGrid(0, 50, 50, 34, 31)
    }
}
