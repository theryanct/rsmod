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
 * roll chance is the Wiki chart's (highs 300-525 per mille, the 19 August 2026 tripled rates),
 * uncapped above 99.
 *
 * Each test empties a full regular bird house on the first space (birdhouse_1). Pinned step rolls,
 * in Birdhouses.empty order: the seed nest roll (1..1000), then per nest roll (1..1000) and, on a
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
            pinLoot(seed = 1000, nests = List(5) { 1000 }) // Level 5: 150 of 1000, all miss.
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
    fun GameTestState.`nest roll chance is the Wiki's 300 per mille at level 99`() {
        val v = varps()
        runGameTest(Birdhouses::class) {
            val loc = fullHouse(v, hunter = 99)
            // Regular house at 99: floor(300 * 98 / 98) = 300 of 1000. 300 hits (split 36: empty
            // nest), 301 and 1000 miss: exactly one nest.
            pinLoot(seed = 1000, nests = listOf(300, 36, 301, 1000, 1000, 1000))
            player.opLoc3(loc) // Empty
            advanceUntil({ player.vars[v.state] == 0 }, timeoutTicks = 10) { "not emptied: ${invDump()}" }
            assertEquals(1, player.inv.count(obj("bird_nest_empty"))) { "300 hits, 301 misses: ${invDump()}" }
            // Every nest, any kind: main (1..10000, hit at <= 1000) also hits 301 and 1000.
            assertEquals(1, nestCount()) { "exactly one nest: ${invDump()}" }
            assertEquals(0, random.pendingCount) { "every pin is one roll of the new shape" }
        }
    }

    @Test
    fun GameTestState.`a boost above 99 raises the nest chance`() {
        val v = varps()
        runGameTest(Birdhouses::class) {
            val loc = fullHouse(v, hunter = 99, boostedTo = 105)
            // Regular house at boosted 105: floor(300 * 104 / 98) = 318 of 1000 (no clamp at 99).
            // 318 hits (split 36: empty nest), 319 and 1000 miss: exactly one nest.
            pinLoot(seed = 1000, nests = listOf(318, 36, 319, 1000, 1000, 1000))
            player.opLoc3(loc) // Empty
            advanceUntil({ player.vars[v.state] == 0 }, timeoutTicks = 10) { "not emptied: ${invDump()}" }
            assertEquals(1, player.inv.count(obj("bird_nest_empty"))) { "318 hits, 319 misses: ${invDump()}" }
            // Every nest, any kind: main (capped at 99, 1..10000, hit at <= 1000) also hits 319 and 1000.
            assertEquals(1, nestCount()) { "exactly one nest: ${invDump()}" }
            assertEquals(0, random.pendingCount) { "every pin is one roll of the new shape" }
        }
    }

    private fun GameTestScope.fullHouse(v: Varps, hunter: Int, boostedTo: Int = hunter): BoundLocInfo {
        val spot = CoordGrid(3677, 3882, 0)
        allocZoneCollision(spot)
        val stand = spot.translateZ(-1)
        allocZoneCollision(stand)
        player.teleport(stand)
        player.clearInv()
        player.setFeature(Feature.NotedGathering, false) // Count the nests unnoted.
        player.setBaseLevel(stats.hunter, hunter)
        player.setCurrentLevel(stats.hunter, boostedTo)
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

    /** Nests of every kind in the inventory (all unnoted: noted gathering is off). */
    private fun GameTestScope.nestCount(): Int =
        NESTS.sumOf { player.inv.count(obj(it)) }

    private fun GameTestScope.invDump(): String =
        player.inv.objs.withIndex().filter { it.value != null }.joinToString {
            "${it.index}=${objTypes[it.value!!].internalName}x${it.value!!.count}"
        }

    private companion object {
        /** Regular house (tier 0 + 1) with the seeded bit (16). */
        const val FULL_NORMAL = 17

        val NESTS =
            listOf(
                "bird_nest_seeds",
                "bird_nest_ring",
                "bird_nest_egg_red",
                "bird_nest_egg_green",
                "bird_nest_egg_blue",
                "bird_nest_empty",
            )
    }
}
