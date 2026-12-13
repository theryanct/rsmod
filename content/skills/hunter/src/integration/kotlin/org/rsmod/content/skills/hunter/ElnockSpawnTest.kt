package org.rsmod.content.skills.hunter

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.entity.npc.NpcWanderRules
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Elnock Inquisitor had a bound Talk-to/Trade/Exchange but no spawn: the generated world spawns
 * skip Puro-Puro. Hunter's spawns.toml (packed by ImplingSpawns) stands him on the Wiki's tile.
 * This checks the toml row's tile: walkable on the real map, and talking to him there (spawned by
 * the test) hands out the starter net and jars.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ElnockSpawnTest {
    @Test
    fun GameTestState.`Elnock's spawn tile is walkable on the real map`() = runAdvancedGameTest { advanced ->
        val real = advanced.readOnly.collision
        val at = spawnTile()
        assertTrue(real.isZoneAllocated(at.x, at.z, at.level)) { "Elnock's tile $at is not on the map" }
        val blocking = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
        assertTrue(real[at.x, at.z, at.level] and blocking == 0) { "Elnock's tile $at is blocked" }
    }

    @Test
    fun GameTestState.`talking to Elnock on his tile gives the starter net and jars`() =
        runGameTest(Implings::class) {
            val type = npcTypes.values.first { it.internalName == "ii_elnock" }
            NpcWanderRules.holdInPlace(type.id)
            val at = spawnTile()
            allocZoneCollision(at)
            val npc = spawnNpc(at, type)
            player.teleport(at.translateX(-1))
            player.clearInv()
            player.opNpc1(npc)
            val net = firstObjType { it.internalName == "hunting_butterfly_net" }
            val jar = firstObjType { it.internalName == "ii_impling_jar" }
            advanceUntil({ player.inv.count(jar) > 0 }, timeoutTicks = 20) { "Elnock gave no jars" }
            assertTrue(player.inv.count(net) == 1) { "Elnock gave no net" }
        }

    @Test
    fun `Elnock's storage packs a net, a repellent and up to 1000 jars`() {
        val full = ElnockStorage(net = 2, repellent = true, jars = ElnockStorage.MAX_JARS)
        assertEquals(full, ElnockStorage.unpack(full.pack()))
        assertEquals(ElnockStorage(), ElnockStorage.unpack(0))
        assertEquals(ElnockStorage(net = 1, jars = 7), ElnockStorage.unpack(ElnockStorage(net = 1, jars = 7).pack()))
    }

    @Test
    fun GameTestState.`Quick-withdraw returns the equipment Elnock holds`() {
        val state = this
        runGameTest(Implings::class) {
            val type = npcTypes.values.first { it.internalName == "ii_elnock" }
            NpcWanderRules.holdInPlace(type.id)
            val at = spawnTile()
            allocZoneCollision(at)
            val npc = spawnNpc(at, type)
            player.teleport(at.translateX(-1))
            player.clearInv()
            val storage = state.cacheTypes.varps.values.first { it.internalName == "hunter_elnock_storage" }
            VarPlayerIntMapSetter.set(player, storage, ElnockStorage(net = 2, repellent = true, jars = 5).pack())
            player.opNpc5(npc)
            val net = firstObjType { it.internalName == "ii_magic_butterfly_net" }
            val repellent = firstObjType { it.internalName == "ii_imp_repellent" }
            val jar = firstObjType { it.internalName == "ii_impling_jar" }
            advanceUntil({ player.inv.count(jar) > 0 }, timeoutTicks = 20) { "Quick-withdraw gave no jars" }
            assertEquals(5, player.inv.count(jar), "jars")
            assertEquals(1, player.inv.count(net), "magic net")
            assertEquals(1, player.inv.count(repellent), "repellent")
            assertEquals(0, player.vars[storage], "storage emptied")
        }
    }

    /** The coords of hunter's spawns.toml row for ii_elnock. */
    private fun spawnTile(): CoordGrid {
        val text =
            checkNotNull(javaClass.classLoader.getResourceAsStream(SPAWNS)) { "$SPAWNS not found" }
                .bufferedReader()
                .use { it.readText() }
        val row = text.substringAfter("npc = 'ii_elnock'", "")
        val coords = Regex("coords = '(\\d+)_(\\d+)_(\\d+)_(\\d+)_(\\d+)'").find(row)
        val (level, mx, mz, lx, lz) = checkNotNull(coords) { "no ii_elnock row in $SPAWNS" }.destructured
        return CoordGrid(mx.toInt() * 64 + lx.toInt(), mz.toInt() * 64 + lz.toInt(), level.toInt())
    }

    private companion object {
        const val SPAWNS = "org/rsmod/content/skills/hunter/spawns.toml"
    }
}
