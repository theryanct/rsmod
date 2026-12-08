package org.rsmod.content.skills.mining.scripts

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.hat
import org.rsmod.api.player.righthand
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.skills.mining.scripts.Mining.Companion.rockOre
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.map.CoordGrid

/** Lovakengj's volcanic sulphur (Wiki): 42 Mining, 35 xp, a breathing filter worn to mine. */
class VolcanicSulphurTest {
    @Test
    fun GameTestState.`sulphur can't be mined without a breathing filter`() =
        runGameTest(Mining::class) {
            val rock = setUp()
            player.opLoc1(rock)
            val text = "You'll choke on the fumes if you try to mine without protection."
            assertTrue(advanceSeeing(text, ticks = 6)) { "no fumes message; at ${player.coords}" }
            assertEquals(0, player.inv.count(objTypes[sulphurType().rockOre]))
        }

    @Test
    fun GameTestState.`a gas mask lets the player mine sulphur for 35 xp`() =
        runGameTest(Mining::class) {
            val rock = setUp()
            player.hat = InvObj(firstObjType { it.internalName == "gasmask" })
            val ore = objTypes[sulphurType().rockOre]
            val xpBefore = player.statMap.getFineXP(stats.mining)
            player.opLoc1(rock)
            advance(ticks = 1)
            random.next = 1 // Miss the 1/256 gem table roll.
            random.then = 0 // Pass the ore success roll.
            advanceUntil({ player.inv.count(ore) > 0 }, timeoutTicks = 30)
            assertEquals(1, player.inv.count(ore))
            assertEquals(350, player.statMap.getFineXP(stats.mining) - xpBefore)
        }

    private fun GameTestScope.sulphurType() = findLocTypes { it.internalName == "sulphur_rock_03" }.first()

    private fun GameTestScope.setUp(): BoundLocInfo {
        player.setFeature(Feature.ResourcesNeverDeplete, false)
        player.setFeature(Feature.NotedGathering, false)
        player.setFeature(Feature.AutoResumeGathering, false)
        val rock = placeMapLoc(CoordGrid(0, 50, 50, 34, 31), sulphurType())
        player.teleport(rock.coords.translateX(-1))
        player.clearInv()
        player.righthand = InvObj(objs.bronze_pickaxe)
        player.stats[stats.mining] = 42
        return rock
    }

    /** Advances up to [ticks], true once a game message containing [text] is seen (they live one tick). */
    private fun GameTestScope.advanceSeeing(text: String, ticks: Int): Boolean {
        repeat(ticks) {
            advance()
            if (client.filterIsInstance<MessageGame>().any { text in it.message }) return true
        }
        return false
    }
}
