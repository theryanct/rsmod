package org.rsmod.content.skills.hunter

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.varp.VarpType
import org.rsmod.map.CoordGrid

/**
 * Bird house fixes (Wiki "Bird house trapping" rev 15423743): Reset rebuilds and places a new
 * house, the nest split is the Wiki's 32 ring / 1 red / 1 green / 1 blue / 65 empty, and the nest
 * roll chance is tripled (Update "Summer Sweep Up - Hunter & Skilling", 19 August 2026).
 *
 * Each test empties a full regular bird house on the first space (birdhouse_1). Pinned step rolls,
 * in Birdhouses.empty order: the seed nest roll (1..1000), then per nest roll (1..10000) and, on a
 * hit, its split roll (1..100). The feather count is an ambient pick, pinned too.
 */
class BirdhouseFixesTest {
    private class Varps(val state: VarpType, val time: VarpType, val transmit: VarpType)

    private fun GameTestState.varps(): Varps =
        Varps(varp("birdhouse_1_state"), varp("birdhouse_1_time"), varp("birdhouse_transmit_a"))

    private fun GameTestState.varp(name: String): VarpType = cacheTypes.varps.values.first { it.internalName == name }

    @Test
    fun GameTestState.`reset empties the house and places a new one from logs and the old clockwork`() {
        val v = varps()
        runGameTest(Birdhouses::class) {
            val loc = fullHouse(v, hunter = 5)
            player.inv[0] = InvObj(obj("logs"))
            player.inv[1] = InvObj(obj("hammer"))
            player.inv[2] = InvObj(obj("chisel"))
            player.setBaseLevel(stats.crafting, 5)
            player.setCurrentLevel(stats.crafting, 5)
            val craftingBefore = player.statMap.getFineXP(stats.crafting)
            pinLoot(seed = 1000, nests = List(5) { 10_000 })
            player.opLoc4(loc) // Reset
            advanceUntil({ player.vars[v.state] != FULL_NORMAL }, timeoutTicks = 10) {
                "reset did nothing: state ${player.vars[v.state]} inv ${invDump()}"
            }
            assertEquals(1, player.vars[v.state]) { "expected a new unseeded regular house; inv ${invDump()}" }
            assertEquals(0, player.inv.count(obj("logs"))) { "the logs weren't used" }
            assertEquals(0, player.inv.count(obj("poh_clockwork_mechanism"))) { "the clockwork wasn't reused" }
            assertEquals(150, player.statMap.getFineXP(stats.crafting) - craftingBefore) { "15 Crafting xp" }
            // Save safety: the new house is in the saved (Perm) state varp.
            relog()
            assertEquals(1, player.vars[v.state]) { "the reset house was lost on relog" }
        }
    }

    @Test
    fun GameTestState.`nest table splits ring, the three eggs and empty as the Wiki`() {
        val v = varps()
        runGameTest(Birdhouses::class) {
            val loc = fullHouse(v, hunter = 99)
            // Every nest roll hits; the splits are 32 ring, 33 red, 34 green, 35 blue, 36 empty.
            pinLoot(seed = 1000, nests = listOf(1, 32, 1, 33, 1, 34, 1, 35, 1, 36))
            player.opLoc3(loc) // Empty
            advanceUntil({ player.vars[v.state] == 0 }, timeoutTicks = 10) { "not emptied: ${invDump()}" }
            val nests = listOf("bird_nest_ring", "bird_nest_egg_red", "bird_nest_egg_green", "bird_nest_egg_blue", "bird_nest_empty")
            for (name in nests) {
                assertEquals(1, player.inv.count(obj(name))) { "$name: inv ${invDump()}" }
            }
        }
    }

    @Test
    fun GameTestState.`nest roll chance is tripled at level 99`() {
        val v = varps()
        runGameTest(Birdhouses::class) {
            val loc = fullHouse(v, hunter = 99)
            // Regular house at 99: 10% before the update (1000 of 10000), 30% after (3000).
            pinLoot(seed = 1000, nests = listOf(2000, 36, 10_000, 10_000, 10_000, 10_000))
            player.opLoc3(loc) // Empty
            advanceUntil({ player.vars[v.state] == 0 }, timeoutTicks = 10) { "not emptied: ${invDump()}" }
            assertEquals(1, player.inv.count(obj("bird_nest_empty"))) { "a 2000 roll should hit 30%: ${invDump()}" }
        }
    }

    @Test
    fun GameTestState.`emptying a regular house gives the 19 August 2026 hunter xp`() {
        val v = varps()
        runGameTest(Birdhouses::class) {
            val loc = fullHouse(v, hunter = 5)
            val before = player.statMap.getFineXP(stats.hunter)
            pinLoot(seed = 1000, nests = List(5) { 10_000 })
            player.opLoc3(loc) // Empty
            advanceUntil({ player.vars[v.state] == 0 }, timeoutTicks = 10) { "not emptied: ${invDump()}" }
            // 112 xp cut by 60% = 44.8 (fine xp is tenths).
            assertEquals(448, player.statMap.getFineXP(stats.hunter) - before) { "regular house hunter xp" }
        }
    }

    private fun GameTestScope.fullHouse(v: Varps, hunter: Int): BoundLocInfo {
        val spot = CoordGrid(3677, 3882, 0)
        allocZoneCollision(spot)
        val stand = spot.translateZ(-1)
        allocZoneCollision(stand)
        player.teleport(stand)
        player.clearInv()
        player.setFeature(Feature.NotedGathering, false) // Count the nests unnoted.
        player.setBaseLevel(stats.hunter, hunter)
        player.setCurrentLevel(stats.hunter, hunter)
        val minutes = (System.currentTimeMillis() / 60_000L).toInt()
        player.setVarp(v.state, FULL_NORMAL)
        player.setVarp(v.time, minutes - 60)
        player.setVarp(v.transmit, 3) // birdhouse_normal_bird (multi index 3)
        return placeMapLoc(spot, findLocTypes { it.internalName == "birdhouse_1" }.first())
    }

    private fun GameTestScope.pinLoot(seed: Int, nests: List<Int>) {
        random.pinAmbient(0) // Feathers: the first of 30/40/50/60.
        random.next = seed
        for (value in nests) random.next = value
    }

    private fun GameTestScope.obj(name: String): UnpackedObjType = firstObjType { it.internalName == name }

    private fun GameTestScope.invDump(): String =
        player.inv.objs.withIndex().filter { it.value != null }.joinToString {
            "${it.index}=${objTypes[it.value!!].internalName}x${it.value!!.count}"
        }

    private companion object {
        /** Regular house (tier 0 + 1) with the seeded bit (16). */
        const val FULL_NORMAL = 17
    }
}
