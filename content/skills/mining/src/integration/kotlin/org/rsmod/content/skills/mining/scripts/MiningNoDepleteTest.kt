package org.rsmod.content.skills.mining.scripts

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.righthand
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.skills.mining.scripts.Mining.Companion.rockEmpty
import org.rsmod.content.skills.mining.scripts.Mining.Companion.rockOre
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.map.CoordGrid

/** "Resources never deplete": rocks, Motherlode veins and Blast Mine walls stay when it's on. */
class MiningNoDepleteTest {
    @Test
    fun GameTestState.`rock never depletes with resources never deplete on`() =
        runGameTest(Mining::class) {
            player.setFeature(Feature.ResourcesNeverDeplete, true)
            player.setFeature(Feature.NotedGathering, true)
            player.setFeature(Feature.AutoResumeGathering, false)
            val type = findLocTypes { it.internalName == "copperrock1" }.first()
            val rock = placeMapLoc(CoordGrid(0, 50, 50, 34, 31), type)
            player.teleport(rock.coords.translateX(-1))
            player.clearInv()
            player.righthand = InvObj(objs.bronze_pickaxe)
            player.stats[stats.mining] = 1
            val ore = objTypes[type.rockOre]
            val note = objTypes.cert(ore)
            val xpBefore = player.statMap.getFineXP(stats.mining)
            player.opLoc1(rock)
            advance(ticks = 1)
            repeat(GATHERS) {
                random.next = 1 // Miss the 1/256 gem table roll.
                random.then = 0 // Pass the ore success roll.
            }
            advanceUntil({ player.inv.count(ore) + player.inv.count(note) >= GATHERS }, timeoutTicks = 80)
            val mined = player.inv.count(ore) + player.inv.count(note)
            assertTrue(mined >= GATHERS) { "expected $GATHERS ore, got $mined" }
            assertExists(rock)
            assertDoesNotExist(rock.coords, type.rockEmpty)
            assertTrue(player.statMap.getFineXP(stats.mining) > xpBefore) { "no mining xp" }
        }

    @Test
    fun GameTestState.`rock depletes with resources never deplete off`() =
        runGameTest(Mining::class) {
            player.setFeature(Feature.ResourcesNeverDeplete, false)
            player.setFeature(Feature.NotedGathering, false)
            player.setFeature(Feature.AutoResumeGathering, false)
            val type = findLocTypes { it.internalName == "copperrock1" }.first()
            val rock = placeMapLoc(CoordGrid(0, 50, 50, 34, 31), type)
            player.teleport(rock.coords.translateX(-1))
            player.clearInv()
            player.righthand = InvObj(objs.bronze_pickaxe)
            player.stats[stats.mining] = 1
            val ore = objTypes[type.rockOre]
            player.opLoc1(rock)
            advance(ticks = 1)
            random.next = 1 // Miss the 1/256 gem table roll.
            random.then = 0 // Pass the ore success roll.
            advanceUntil({ player.inv.count(ore) > 0 }, timeoutTicks = 30)
            assertEquals(1, player.inv.count(ore))
            assertDoesNotExist(rock)
            assertExists(rock.coords, type.rockEmpty)
        }

    @Test
    fun GameTestState.`motherlode vein never depletes with resources never deplete on`() =
        runGameTest(Motherlode::class) {
            player.setFeature(Feature.ResourcesNeverDeplete, true)
            val vein = setUpVein()
            val paydirt = firstObjType { it.internalName == "paydirt" }
            val xpBefore = player.statMap.getFineXP(stats.mining)
            player.opLoc1(vein.loc)
            advance(ticks = 1)
            random.next = 0 // First pay-dirt: pass the success roll.
            random.then = 0 // Depletion timer roll: deplete as soon as allowed.
            repeat(GATHERS - 1) { random.then = 0 } // Later pay-dirt: pass the success roll.
            advanceUntil({ player.inv.count(paydirt) >= GATHERS }, timeoutTicks = 80)
            val mined = player.inv.count(paydirt)
            assertTrue(mined >= GATHERS) { "expected $GATHERS pay-dirt, got $mined" }
            assertExists(vein.loc.coords, vein.active)
            assertDoesNotExist(vein.loc.coords, vein.depleted)
            assertTrue(player.statMap.getFineXP(stats.mining) > xpBefore) { "no mining xp" }
        }

    @Test
    fun GameTestState.`motherlode vein depletes with resources never deplete off`() =
        runGameTest(Motherlode::class) {
            player.setFeature(Feature.ResourcesNeverDeplete, false)
            val vein = setUpVein()
            val paydirt = firstObjType { it.internalName == "paydirt" }
            player.opLoc1(vein.loc)
            advance(ticks = 1)
            random.next = 0 // Pass the success roll.
            random.then = 0 // Depletion timer roll: deplete as soon as allowed.
            advanceUntil({ player.inv.count(paydirt) > 0 }, timeoutTicks = 30)
            assertEquals(1, player.inv.count(paydirt))
            assertDoesNotExist(vein.loc.coords, vein.active)
            assertExists(vein.loc.coords, vein.depleted)
        }

    @Test
    fun GameTestState.`blast mine wall is back after the blast with resources never deplete on`() =
        runGameTest(BlastMine::class) {
            player.setFeature(Feature.ResourcesNeverDeplete, true)
            val coords = blastAndWait()
            assertExists(coords, locType("blast_mining_wall_01"))
            assertDoesNotExist(coords, locType("blast_mining_wall_destroyed_01"))
        }

    @Test
    fun GameTestState.`blast mine wall shatters with resources never deplete off`() =
        runGameTest(BlastMine::class) {
            player.setFeature(Feature.ResourcesNeverDeplete, false)
            val coords = blastAndWait()
            assertExists(coords, locType("blast_mining_wall_destroyed_01"))
            assertDoesNotExist(coords, locType("blast_mining_wall_01"))
        }

    private class Vein(val loc: BoundLocInfo, val active: LocType, val depleted: LocType)

    private fun GameTestScope.locType(name: String): UnpackedLocType =
        findLocTypes { it.internalName == name }.first()

    /** A lower-level vein from the mine's own data file (motherlode.tsv), placed as active. */
    private fun GameTestScope.setUpVein(): Vein {
        val stream = Motherlode::class.java.getResourceAsStream("/org/rsmod/content/skills/mining/motherlode.tsv")
        assertNotNull(stream)
        val row =
            stream.bufferedReader().use { it.readLines() }
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .map { it.split('\t') }
                .first { it[0] == "vein" && it[4].toInt() == 0 }
        val coords = CoordGrid(row[2].toInt(), row[3].toInt(), row[4].toInt())
        val depleted = locType(row[1])
        val active = locType(row[1].replace("_depleted_", "_ore_"))
        val loc = placeMapLoc(coords, active)
        player.teleport(coords.translateX(-1))
        player.clearInv()
        player.righthand = InvObj(objs.bronze_pickaxe)
        player.stats[stats.mining] = 30 // Motherlode's lower-level requirement.
        return Vein(loc, active, depleted)
    }

    /** Lights a placed loaded wall (pot), steps away and waits out the fuse; returns its tile. */
    private fun GameTestScope.blastAndWait(): CoordGrid {
        // The blasted ore is dropped as the player's own obj, which needs an observer id.
        if (player.observerUUID == null) player.observerUUID = 1L
        val burning = locType("blast_mining_wall_burning_01")
        val pot = placeMapLoc(CoordGrid(0, 50, 50, 34, 31), locType("blast_mining_wall_pot_01"))
        player.teleport(pot.coords.translateX(-1))
        player.clearInv()
        player.inv[0] = InvObj(objs.tinderbox)
        player.stats[stats.mining] = 43
        player.opLoc1(pot)
        advanceUntil({ locExists(pot.coords, burning) }, timeoutTicks = 10)
        assertExists(pot.coords, burning)
        player.teleport(pot.coords.translateX(-4)) // Out of the blast.
        advanceUntil({ !locExists(pot.coords, burning) }, timeoutTicks = 20)
        assertDoesNotExist(pot.coords, burning)
        return pot.coords
    }

    private companion object {
        const val GATHERS = 5
    }
}
