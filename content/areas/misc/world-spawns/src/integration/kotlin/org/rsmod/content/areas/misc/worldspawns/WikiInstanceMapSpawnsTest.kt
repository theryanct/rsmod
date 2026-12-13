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
 * The spawns npcs_members.toml gained from the Wiki dungeon maps allowed in
 * tools/wiki-spawns/spawn_region_check.py (INSTANCE_MAP_ALLOW, 2026-12-13): every one names a
 * cache npc and stands, whole footprint, on walkable tiles of the booted server's real map. A
 * Wiki map that draws an instance's template copy would put its pins on blank or blocked tiles.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WikiInstanceMapSpawnsTest {
    @Test
    fun GameTestState.`dungeon map spawns stand on walkable tiles`() =
        runAdvancedGameTest { advanced ->
            val real = advanced.readOnly.collision
            val byName = cacheTypes.npcs.values.associateBy { it.internalName }
            val spawns = addedSpawns()
            check(spawns.size >= 1000) { "only ${spawns.size} spawns below the marker" }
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

    private fun addedSpawns(): List<Pair<String, CoordGrid>> {
        val text = File(repoRoot(), TOML).readText()
        val start = text.indexOf(MARKER)
        check(start >= 0) { "no '$MARKER' in $TOML" }
        return SPAWN.findAll(text.substring(start))
            .map { m ->
                val (level, mx, mz, lx, lz) = m.groupValues[2].split("_").map(String::toInt)
                m.groupValues[1] to CoordGrid(mx * 64 + lx, mz * 64 + lz, level)
            }
            .toList()
    }

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").isFile) dir = dir.parentFile
        return checkNotNull(dir) { "no settings.gradle.kts above the working directory" }
    }

    private companion object {
        const val TOML =
            "content/areas/misc/world-spawns/src/main/resources/org/rsmod/content/areas/misc/" +
                "worldspawns/npcs_members.toml"
        const val MARKER = "# Added 2026-12-13:"
        val SPAWN = Regex("npc = '([^']+)'\\ncoords = '([^']+)'")
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
