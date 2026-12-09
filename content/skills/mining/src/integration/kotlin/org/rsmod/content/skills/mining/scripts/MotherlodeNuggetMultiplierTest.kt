package org.rsmod.content.skills.mining.scripts

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.setMinigamePointMultiplier
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid

/**
 * Golden nuggets scale with the minigame point multiplier (Ryan 12-06): one pay-dirt deposited in
 * the hopper with the nugget roll passed puts 1 nugget in the sack at 1x (the Wiki) and 3 at 3x.
 * Ores are not multiplied.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MotherlodeNuggetMultiplierTest {
    @Test
    fun GameTestState.`a nugget roll gives one nugget at 1x`() =
        deposit(multiplier = null, expected = 1)

    @Test
    fun GameTestState.`a nugget roll gives three nuggets at 3x`() =
        deposit(multiplier = 3, expected = 3)

    private fun GameTestState.deposit(multiplier: Int?, expected: Int) {
        val nuggets = cacheTypes.varps.values.first { it.internalName == "motherlode_sack_nugget" }
        val coal = cacheTypes.varps.values.first { it.internalName == "motherlode_sack_coal" }
        val paydirt = cacheTypes.objs.values.first { it.internalName == "paydirt" }
        val hopper = cacheTypes.locs.types.values.first { it.internalName == "motherlode_hopper" }
        runGameTest(Motherlode::class) {
            allocZoneCollision(TILE)
            player.teleport(TILE)
            player.setBaseLevel(stats.mining, 99)
            player.setCurrentLevel(stats.mining, 99)
            player.setMinigamePointMultiplier(multiplier)
            player.inv[0] = InvObj(paydirt, 1)
            advance(ticks = 1)
            val loc = placeMapLoc(TILE.translate(1, 0), hopper)
            random.next = 2 // The 1-in-30 strut break roll: no break.
            random.then = 0 // The pay-dirt's first roll (nugget): passed.
            player.opLoc1(loc)
            advance(ticks = 4)
            assertEquals(expected, player.vars[nuggets]) { "nuggets in the sack" }
            assertEquals(0, player.vars[coal]) { "coal in the sack" }
        }
    }

    /**
     * Ryan 12-07 (no nuggets at 100x): 1000 pay-dirt through the real roll path (seeded random)
     * give nuggets at the Wiki rate, 3.125% (mean 31 hits, +-3 sd = 15..48), and a sack search puts
     * every one of them (x100) in the inventory.
     */
    @Test
    fun GameTestState.`a thousand pay-dirt at 100x give wiki-rate nuggets into the inventory`() {
        val nuggetVarp =
            cacheTypes.varps.values.first { it.internalName == "motherlode_sack_nugget" }
        val pending = cacheTypes.varps.values.first { it.internalName == "motherlode_pending" }
        val nugget = cacheTypes.objs.values.first { it.internalName == "motherlode_nugget" }
        val sack = cacheTypes.locs.types.values.first { it.internalName == "motherlode_sack" }
        runGameTest(Motherlode::class) {
            allocZoneCollision(TILE)
            player.teleport(TILE)
            player.setBaseLevel(stats.mining, 99)
            player.setCurrentLevel(stats.mining, 99)
            player.setMinigamePointMultiplier(100)
            VarPlayerIntMapSetter.set(player, pending, 1000)
            advance(ticks = 1)
            val loc = placeMapLoc(TILE.translate(1, 0), sack)
            player.opLoc1(loc)
            advance(ticks = 4)
            val got = player.inv.count(nugget)
            assertEquals(0, got % 100) { "nuggets come in hundreds at 100x: $got" }
            assertTrue(got / 100 in 15..48) { "nugget hits ${got / 100} of 1000 (Wiki ~31)" }
            assertEquals(0, player.vars[nuggetVarp]) { "nuggets left in the sack" }
        }
    }

    /**
     * A 100x nugget hit (100 in the sack) must not fill the 81-space sack: pay-dirt still goes in.
     */
    @Test
    fun GameTestState.`nuggets in the sack don't stop the next deposit`() {
        val nuggetVarp =
            cacheTypes.varps.values.first { it.internalName == "motherlode_sack_nugget" }
        val paydirt = cacheTypes.objs.values.first { it.internalName == "paydirt" }
        val hopper = cacheTypes.locs.types.values.first { it.internalName == "motherlode_hopper" }
        runGameTest(Motherlode::class) {
            allocZoneCollision(TILE)
            player.teleport(TILE)
            player.setBaseLevel(stats.mining, 99)
            player.setCurrentLevel(stats.mining, 99)
            VarPlayerIntMapSetter.set(player, nuggetVarp, 100)
            player.inv[0] = InvObj(paydirt, 1)
            advance(ticks = 1)
            val loc = placeMapLoc(TILE.translate(1, 0), hopper)
            player.opLoc1(loc)
            advance(ticks = 4)
            assertEquals(0, player.inv.count(paydirt)) { "the pay-dirt went in" }
        }
    }

    private companion object {
        val TILE = CoordGrid(0, 50, 50, 10, 10)
    }
}
