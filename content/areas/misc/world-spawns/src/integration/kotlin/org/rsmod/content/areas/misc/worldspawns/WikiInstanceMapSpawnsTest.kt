package org.rsmod.content.areas.misc.worldspawns

import java.io.File
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * npcs_members_dungeons.toml, the spawns of the Wiki dungeon maps in
 * tools/wiki-spawns/spawn_region_check.py's INSTANCE_MAP_OWN_FILE: every one names a cache npc and
 * stands, whole footprint, on walkable tiles of the booted server's real map. A Wiki map that
 * draws an instance's template copy would put its pins on blank or blocked tiles.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WikiInstanceMapSpawnsTest {
    @Test
    fun GameTestState.`dungeon map spawns stand on walkable tiles`() =
        runAdvancedGameTest { advanced ->
            val real = advanced.readOnly.collision
            val byName = cacheTypes.npcs.values.associateBy { it.internalName }
            val spawns = dungeonSpawns()
            check(spawns.size >= 1000) { "only ${spawns.size} spawns in $TOML" }
            val bad = ArrayList<String>()
            for ((npc, at) in spawns) {
                val type = byName[npc]
                if (type == null) {
                    bad += "$npc at $at: no such cache npc"
                    continue
                }
                for (x in 0 until type.size) {
                    for (z in 0 until type.size) {
                        val c = at.translate(x, z)
                        if (!walkable(real, c)) bad += "$npc (size ${type.size}) at $at: $c not walkable"
                    }
                }
            }
            check(bad.isEmpty()) { "${bad.size} of ${spawns.size} spawns:\n" + bad.joinToString("\n") }
        }

    private fun walkable(map: CollisionFlagMap, c: CoordGrid): Boolean =
        map.isZoneAllocated(c.x, c.z, c.level) && map[c.x, c.z, c.level] and BLOCKING == 0

    private fun dungeonSpawns(): List<Pair<String, CoordGrid>> =
        SPAWN.findAll(File(repoRoot(), TOML).readText())
            .map { m ->
                val (level, mx, mz, lx, lz) = m.groupValues[2].split("_").map(String::toInt)
                m.groupValues[1] to CoordGrid(mx * 64 + lx, mz * 64 + lz, level)
            }
            .toList()

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").isFile) dir = dir.parentFile
        return checkNotNull(dir) { "no settings.gradle.kts above the working directory" }
    }

    private companion object {
        const val TOML =
            "content/areas/misc/world-spawns/src/main/resources/org/rsmod/content/areas/misc/" +
                "worldspawns/npcs_members_dungeons.toml"
        val SPAWN = Regex("npc = '([^']+)'\\ncoords = '([^']+)'")
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
