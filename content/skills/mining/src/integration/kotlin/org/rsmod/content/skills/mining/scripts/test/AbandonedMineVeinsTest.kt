package org.rsmod.content.skills.mining.scripts.test

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.righthand
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.skills.mining.scripts.Mining
import org.rsmod.content.skills.mining.scripts.Mining.Companion.rockEmpty
import org.rsmod.content.skills.mining.scripts.Mining.Companion.rockOre
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.map.CoordGrid

/**
 * Abandoned Mine ore veins (Wiki "<Ore> ore vein": variants of the ore rocks, same Mining info):
 * each shape depletes to the cache's depleted wall of the same shape.
 */
class AbandonedMineVeinsTest {
    @Test
    fun GameTestState.`a left tin vein gives tin ore and 17_5 xp and depletes to the left wall`() =
        runGameTest(Mining::class) {
            mineAndDeplete("lotr_mine_wall_tin_l", "lotr_mine_wall_depleted_l", level = 1, xp = 175)
        }

    @Test
    fun GameTestState.`a single coal vein gives coal and 50 xp and depletes to the single wall`() =
        runGameTest(Mining::class) {
            val depleted = "lotr_mine_wall_depleted_single"
            mineAndDeplete("lotr_mine_wall_coal_single", depleted, level = 30, xp = 500)
        }

    @Test
    fun GameTestState.`a mithril vein needs 55 mining`() =
        runGameTest(Mining::class) {
            val type = locType("lotr_mine_wall_mithril_mid")
            val vein = setUp(type, level = 54)
            player.opLoc1(vein)
            val text = "You need a Mining level of 55 to mine this rock."
            assertTrue(advanceSeeing(text, ticks = 6)) { "no level message; at ${player.coords}" }
            assertEquals(0, player.inv.count(objTypes[type.rockOre]))
            assertExists(vein)
        }

    private fun GameTestScope.mineAndDeplete(name: String, depleted: String, level: Int, xp: Int) {
        val type = locType(name)
        val empty = locType(depleted)
        assertEquals(empty.id, type.rockEmpty.id) { "$name depletes to the wrong wall" }
        val vein = setUp(type, level)
        val ore = objTypes[type.rockOre]
        val xpBefore = player.statMap.getFineXP(stats.mining)
        player.opLoc1(vein)
        advance(ticks = 1)
        random.next = 1 // Miss the 1/256 gem table roll.
        random.then = 0 // Pass the ore success roll.
        advanceUntil({ player.inv.count(ore) > 0 }, timeoutTicks = 30)
        assertEquals(1, player.inv.count(ore))
        assertEquals(xp, player.statMap.getFineXP(stats.mining) - xpBefore)
        assertDoesNotExist(vein)
        assertExists(vein.coords, empty)
    }

    private fun GameTestScope.locType(name: String): UnpackedLocType =
        findLocTypes { it.internalName == name }.first()

    private fun GameTestScope.setUp(type: UnpackedLocType, level: Int): BoundLocInfo {
        player.setFeature(Feature.ResourcesNeverDeplete, false)
        player.setFeature(Feature.NotedGathering, false)
        player.setFeature(Feature.AutoResumeGathering, false)
        val vein = placeMapLoc(CoordGrid(0, 50, 50, 34, 31), type)
        player.teleport(vein.coords.translateX(-1))
        player.clearInv()
        player.righthand = InvObj(objs.bronze_pickaxe)
        player.stats[stats.mining] = level
        return vein
    }

    /** Advances up to [ticks]; true once a game message containing [text] is seen. */
    private fun GameTestScope.advanceSeeing(text: String, ticks: Int): Boolean {
        repeat(ticks) {
            advance()
            if (client.filterIsInstance<MessageGame>().any { text in it.message }) return true
        }
        return false
    }
}
