package org.rsmod.content.skills.mining.scripts.test

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.righthand
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.skills.mining.scripts.SpecialRocks
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid

/**
 * Ash piles (Wiki "Ash pile": 22 Mining; Pre-roll: Template:MiningPreGemDropTable, "they can still
 * receive gems"): each attempt takes the mining gem pre-roll first, as barronite rocks do.
 */
class AshPileTest {
    @Test
    fun GameTestState.`a gem pre-roll hit gives a gem and no ash or xp`() =
        runGameTest(SpecialRocks::class) {
            val pile = setUp(locType("fossil_ashpile"), level = 22)
            val sapphire = objType("uncut_sapphire")
            val xpBefore = player.statMap.getFineXP(stats.mining)
            player.opLoc1(pile)
            advance(ticks = 1)
            random.next = 0 // Hit the 1/256 gem table roll.
            random.then = 80 // Gem table: sapphire (71..102 of 128).
            advanceUntil({ player.inv.count(sapphire) > 0 }, timeoutTicks = 30)
            assertEquals(1, player.inv.count(sapphire))
            assertEquals(0, player.inv.count(objType("fossil_volcanic_ash")))
            assertEquals(0, player.inv.count(objType("soda_ash")))
            assertEquals(0, player.statMap.getFineXP(stats.mining) - xpBefore)
            assertExists(pile)
        }

    private fun GameTestScope.locType(name: String): UnpackedLocType =
        findLocTypes { it.internalName == name }.first()

    private fun GameTestScope.objType(name: String): UnpackedObjType =
        objTypes.values.first { it.internalName == name }

    private fun GameTestScope.setUp(type: UnpackedLocType, level: Int): BoundLocInfo {
        player.setFeature(Feature.ResourcesNeverDeplete, false)
        player.setFeature(Feature.NotedGathering, false)
        player.setFeature(Feature.AutoResumeGathering, false)
        val pile = placeMapLoc(CoordGrid(0, 50, 50, 34, 31), type)
        player.teleport(pile.coords.translateX(-1))
        player.clearInv()
        player.righthand = InvObj(objs.bronze_pickaxe)
        player.stats[stats.mining] = level
        return pile
    }
}
