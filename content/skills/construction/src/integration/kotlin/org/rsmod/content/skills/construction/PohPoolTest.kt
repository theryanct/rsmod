package org.rsmod.content.skills.construction

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.config.refs.varps
import org.rsmod.api.player.poison.applyPoison
import org.rsmod.api.player.poison.isPoisoned
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.map.CoordGrid

/**
 * Construction P2a utilities (Wiki pool pages): "Drink" restores by tier. Restoration: special
 * attack only. Ornate rejuvenation: special, run, prayer, drained stats, Hitpoints and poison; a
 * boosted stat is left boosted.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PohPoolTest {
    @Test
    fun GameTestState.`restoration pool restores only the special attack`() =
        runGameTest(PohFurniture::class) {
            drain()
            drink(loc("poh_pool_restoration"))
            assertTrue(player.vars[varps.sa_energy] == SPECIAL_FULL) { "spec ${player.vars[varps.sa_energy]}" }
            // Run energy regenerates by itself each tick; the restoration pool leaves it well short of full.
            assertTrue(player.runEnergy < constants.run_max_energy / 2) { "run ${player.runEnergy}" }
            assertTrue(player.stat(stats.prayer) == 1) { "prayer restored by the restoration pool" }
        }

    @Test
    fun GameTestState.`ornate pool restores everything and keeps boosts`() =
        runGameTest(PohFurniture::class) {
            drain()
            drink(loc("poh_pool_regeneration"))
            assertTrue(player.vars[varps.sa_energy] == SPECIAL_FULL) { "spec ${player.vars[varps.sa_energy]}" }
            assertTrue(player.runEnergy == constants.run_max_energy) { "run ${player.runEnergy}" }
            assertTrue(player.stat(stats.prayer) == 70) { "prayer" }
            assertTrue(player.stat(stats.attack) == 70) { "attack" }
            assertTrue(player.stat(stats.hitpoints) == 70) { "hitpoints" }
            assertTrue(player.stat(stats.strength) == 80) { "strength boost kept" }
            assertFalse(player.isPoisoned)
        }

    /** Wiki "Dark altar": Venerate swaps to Arceuus, and again back to the standard spellbook. */
    @Test
    fun GameTestState.`dark altar swaps to arceuus and back`() =
        runGameTest(PohFurniture::class) {
            allocZoneCollision(TILE)
            player.teleport(TILE)
            advance(ticks = 1)
            val altar = placeMapLoc(TILE.translate(1, 0), loc("poh_altar_dark"))
            player.opLoc1(altar)
            advance(ticks = 4)
            assertTrue(player.vars[varbits.spellbook] == ARCEUUS) { "book ${player.vars[varbits.spellbook]}" }
            player.opLoc1(altar)
            advance(ticks = 4)
            assertTrue(player.vars[varbits.spellbook] == 0) { "book ${player.vars[varbits.spellbook]}" }
        }

    /** Unlock gate (Ryan 12-08): the ancient altar refuses until Desert Treasure is complete. */
    @Test
    fun GameTestState.`ancient altar needs desert treasure`() =
        runGameTest(PohFurniture::class) {
            allocZoneCollision(TILE)
            player.teleport(TILE)
            advance(ticks = 1)
            val dt = cacheTypes.varbits.types.values.first { it.internalName == "deserttreasure" }
            val altar = placeMapLoc(TILE.translate(1, 0), loc("poh_altar_ancient"))
            player.opLoc1(altar)
            advance(ticks = 4)
            assertTrue(player.vars[varbits.spellbook] == 0) { "refused: book ${player.vars[varbits.spellbook]}" }
            VarPlayerIntMapSetter.set(player, dt, 15)
            player.opLoc1(altar)
            advance(ticks = 4)
            assertTrue(player.vars[varbits.spellbook] == ANCIENTS) { "allowed: book ${player.vars[varbits.spellbook]}" }
        }

    private fun GameTestScope.drain() {
        allocZoneCollision(TILE)
        player.teleport(TILE)
        for (stat in listOf(stats.prayer, stats.attack, stats.hitpoints, stats.strength)) player.setBaseLevel(stat, 70)
        player.setCurrentLevel(stats.prayer, 1)
        player.setCurrentLevel(stats.attack, 10)
        player.setCurrentLevel(stats.hitpoints, 20)
        player.setCurrentLevel(stats.strength, 80)
        player.setVarp(varps.sa_energy, 0)
        player.runEnergy = 0
        player.applyPoison(6)
        advance(ticks = 1)
    }

    private fun GameTestState.loc(name: String): UnpackedLocType =
        cacheTypes.locs.types.values.first { it.internalName == name }

    private fun GameTestScope.drink(type: UnpackedLocType) {
        val pool = placeMapLoc(TILE.translate(1, 0), type)
        player.opLoc1(pool)
        advance(ticks = 4)
    }

    private companion object {
        const val SPECIAL_FULL = 1000
        const val ARCEUUS = 3
        const val ANCIENTS = 1
        val TILE = CoordGrid(0, 50, 50, 10, 10)
    }
}
