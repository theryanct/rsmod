package org.rsmod.content.skills.woodcutting.scripts

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.content
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.righthand
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting.Companion.treeLevelReq
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting.Companion.treeLogs
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting.Companion.treeStump
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid

/**
 * "Resources never deplete" on: a timed-despawn tree keeps standing past its despawn timer while
 * logs and xp keep coming. (The feature-off path is `cut down timed-despawn tree` in
 * [WoodcuttingScriptTest], which runs the same steps with the feature off.)
 */
class WoodcuttingNoDepleteTest {
    @Test
    fun GameTestState.`timed-despawn tree never depletes with resources never deplete on`() =
        runGameTest(Woodcutting::class) {
            player.setFeature(Feature.ResourcesNeverDeplete, true)
            // Noted logs stack, so the inventory never fills during the long chop.
            player.setFeature(Feature.NotedGathering, true)
            val type = findLocType(content.tree) { it.hasParam(params.despawn_time) }
            val tree = placeMapLoc(CoordGrid(0, 50, 50, 34, 31), type)
            val logs = objTypes[type.treeLogs]
            val note = objTypes.cert(logs)
            player.teleport(tree.coords.translateX(-1))
            player.clearInv()

            player.righthand = InvObj(objs.bronze_axe)
            player.stats[stats.woodcutting] = type.treeLevelReq
            val xpBefore = player.statMap.getFineXP(stats.woodcutting)
            player.opLoc1(tree)
            advance(ticks = 3)

            random.next = 0 // Set random roll to guarantee log success rate.
            random.then = 1 // Bird nest roll misses.
            advance(ticks = 1)
            assertTrue(player.inv.count(logs) + player.inv.count(note) > 0) { "no logs on the first cut" }
            val controller = conRepo.findExact(tree.coords)
            assertNotNull(controller)

            // Past the point where the tree would turn into a stump (see the feature-off test).
            advance(ticks = controller.durationStart - 1)
            val before = player.inv.count(logs) + player.inv.count(note)
            repeat(FORCED_CUTS) {
                random.next = 0 // Set random roll to guarantee log success rate.
                random.then = 1 // Bird nest roll misses.
                player.actionDelay = mapClock.cycle // Force a log cut this tick.
                advance(ticks = 1)
                assertExists(tree)
                assertDoesNotExist(tree.coords, type.treeStump)
            }
            val after = player.inv.count(logs) + player.inv.count(note)
            assertTrue(after >= before + FORCED_CUTS) { "expected $FORCED_CUTS more logs: before=$before after=$after" }
            assertTrue(player.statMap.getFineXP(stats.woodcutting) > xpBefore) { "no woodcutting xp" }
        }

    private companion object {
        const val FORCED_CUTS = 5
    }
}
