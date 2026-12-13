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
import org.rsmod.content.skills.mining.scripts.SpecialRocks
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid

/**
 * Barronite rocks (Wiki "Barronite rocks": 14 Mining; shards 4-6 at 16 xp or a deposit at 32 xp;
 * the rock depletes 20 seconds (33 ticks) after it starts being mined and is back after 1 minute).
 */
class BarroniteRocksTest {
    @Test
    fun GameTestState.`a success can give 4 to 6 barronite shards and 16 xp`() =
        runGameTest(SpecialRocks::class) {
            val rock = setUp(locType("camdozaalrock1"), level = 14)
            val shards = objType("camdozaal_barronite_shard")
            val xpBefore = player.statMap.getFineXP(stats.mining)
            player.opLoc1(rock)
            advance(ticks = 1)
            random.next = 1 // Miss the 1/256 gem table roll.
            random.then = 0 // Pass the success roll.
            random.then = 1 // Weighted pick: shards (76/100).
            random.then = 5 // Shard quantity (4-6).
            advanceUntil({ player.inv.count(shards) > 0 }, timeoutTicks = 30)
            assertEquals(5, player.inv.count(shards))
            assertEquals(160, player.statMap.getFineXP(stats.mining) - xpBefore)
            assertExists(rock)
        }

    @Test
    fun GameTestState.`a success can give a barronite deposit and 32 xp`() =
        runGameTest(SpecialRocks::class) {
            val rock = setUp(locType("camdozaalrock2"), level = 14)
            val deposit = objType("camdozaal_barronite_deposit")
            val xpBefore = player.statMap.getFineXP(stats.mining)
            player.opLoc1(rock)
            advance(ticks = 1)
            random.next = 1 // Miss the 1/256 gem table roll.
            random.then = 0 // Pass the success roll.
            random.then = 100 // Weighted pick: deposit (24/100).
            advanceUntil({ player.inv.count(deposit) > 0 }, timeoutTicks = 30)
            assertEquals(1, player.inv.count(deposit))
            assertEquals(320, player.statMap.getFineXP(stats.mining) - xpBefore)
        }

    @Test
    fun GameTestState.`a gem pre-roll hit gives a gem and no barronite or xp`() =
        runGameTest(SpecialRocks::class) {
            val rock = setUp(locType("camdozaalrock1"), level = 14)
            val sapphire = objType("uncut_sapphire")
            val xpBefore = player.statMap.getFineXP(stats.mining)
            player.opLoc1(rock)
            advance(ticks = 1)
            random.next = 0 // Hit the 1/256 gem table roll.
            random.then = 80 // Gem table: sapphire (71..102 of 128).
            advanceUntil({ player.inv.count(sapphire) > 0 }, timeoutTicks = 30)
            assertEquals(1, player.inv.count(sapphire))
            assertEquals(0, player.inv.count(objType("camdozaal_barronite_shard")))
            assertEquals(0, player.inv.count(objType("camdozaal_barronite_deposit")))
            assertEquals(0, player.statMap.getFineXP(stats.mining) - xpBefore)
            assertExists(rock)
        }

    @Test
    fun GameTestState.`a barronite rock depletes 33 ticks after mining starts and is back 100 later`() =
        runGameTest(SpecialRocks::class) {
            val type = locType("camdozaalrock1")
            val empty = locType("camdozaalrock1_empty")
            val rock = setUp(type, level = 99)
            player.opLoc1(rock)
            advance(ticks = 30)
            assertExists(rock)
            advanceUntil({ locExists(rock.coords, empty) }, timeoutTicks = 10)
            assertDoesNotExist(rock)
            assertExists(rock.coords, empty)
            advanceUntil({ locExists(rock.coords, type) }, timeoutTicks = 110)
            assertExists(rock.coords, type)
        }

    @Test
    fun GameTestState.`barronite rocks need 14 mining`() =
        runGameTest(SpecialRocks::class) {
            val rock = setUp(locType("camdozaalrock2"), level = 13)
            player.opLoc1(rock)
            val text = "You need a Mining level of 14 to mine this rock."
            assertTrue(advanceSeeing(text, ticks = 6)) { "no level message; at ${player.coords}" }
            assertEquals(0, player.inv.count(objType("camdozaal_barronite_shard")))
            assertEquals(0, player.inv.count(objType("camdozaal_barronite_deposit")))
            assertExists(rock)
        }

    private fun GameTestScope.locType(name: String): UnpackedLocType =
        findLocTypes { it.internalName == name }.first()

    private fun GameTestScope.objType(name: String): UnpackedObjType =
        objTypes.values.first { it.internalName == name }

    private fun GameTestScope.setUp(type: UnpackedLocType, level: Int): BoundLocInfo {
        player.setFeature(Feature.ResourcesNeverDeplete, false)
        player.setFeature(Feature.NotedGathering, false)
        player.setFeature(Feature.AutoResumeGathering, false)
        val rock = placeMapLoc(CoordGrid(0, 50, 50, 34, 31), type)
        player.teleport(rock.coords.translateX(-1))
        player.clearInv()
        player.righthand = InvObj(objs.bronze_pickaxe)
        player.stats[stats.mining] = level
        return rock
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
