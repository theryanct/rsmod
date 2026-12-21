package org.rsmod.content.travel.minecarts

import java.io.File
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.entity.npc.NpcWanderRules
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Lassin, the Northern Tundras conductor, was the one station conductor without a spawn. The Wiki
 * puts her on 1648,3929, which is blocked on the map, so her row stands her one tile west. This
 * checks that row: you walk from where the minecart drops you to a tile beside her on the real map,
 * and her Travel opens the list of stations.
 */
@Execution(ExecutionMode.SAME_THREAD)
class LassinConductorTest {
    @Test
    fun GameTestState.`Lassin stands where a traveller walks up to her`() = runAdvancedGameTest { advanced ->
        val real = advanced.readOnly.collision
        val at = spawnTile()
        assertTrue(real.isZoneAllocated(at.x, at.z, at.level)) { "Lassin's tile $at is not on the map" }
        val blocking = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
        assertTrue(real[at.x, at.z, at.level] and blocking == 0) { "Lassin's tile $at is blocked" }
        val route =
            RouteFinding(real)
                .findRoute(
                    level = at.level,
                    srcX = ARRIVAL.x,
                    srcZ = ARRIVAL.z,
                    destX = at.x,
                    destZ = at.z,
                    moveNear = false,
                )
        assertTrue(route.success) { "no way on foot from the minecart's arrival tile $ARRIVAL to $at" }
    }

    @Test
    fun GameTestState.`Lassin's Travel opens the list of stations`() =
        runGameTest(LovakengjMinecarts::class) {
            val type = npcTypes.values.first { it.internalName == LASSIN }
            NpcWanderRules.holdInPlace(type.id)
            val at = spawnTile()
            allocZoneCollision(at)
            val npc = spawnNpc(at, type)
            player.teleport(at.translate(-1, 3))
            advance(ticks = 1)
            assertTrue(type.op[2].equals("Travel", ignoreCase = true)) { "Lassin's options: ${type.op.toList()}" }
            player.opNpc3(npc)
            advanceUntil({ player.ui.containsModal(interfaces.menu) }, timeoutTicks = 10) {
                "no list of stations; at ${player.coords}"
            }
        }

    /** The coords of her row in the world spawns. */
    private fun spawnTile(): CoordGrid {
        val row = File(repoRoot(), SPAWNS).readText().substringAfter("npc = '$LASSIN'", "")
        val coords = Regex("coords = '(\\d+)_(\\d+)_(\\d+)_(\\d+)_(\\d+)'").find(row)
        val (level, mx, mz, lx, lz) = checkNotNull(coords) { "no $LASSIN row in $SPAWNS" }.destructured
        return CoordGrid(mx.toInt() * 64 + lx.toInt(), mz.toInt() * 64 + lz.toInt(), level.toInt())
    }

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").isFile) dir = dir.parentFile
        return checkNotNull(dir) { "no settings.gradle.kts above the working directory" }
    }

    private companion object {
        const val LASSIN = "lovakengj_minecart_northern_tundras"
        const val SPAWNS =
            "content/areas/misc/world-spawns/src/main/resources/org/rsmod/content/areas/misc/" +
                "worldspawns/npcs_members_infobox.toml"
        /** LovakengjMinecarts' arrival tile at the Northern Tundras. */
        val ARRIVAL = CoordGrid(1648, 3931, 0)
    }
}
