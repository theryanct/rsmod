package org.rsmod.content.quests.worldcheck

import java.io.File
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.playthrough.PlaythroughNames
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Every fishing spot spawn (npc types named "Fishing spot" / "Rod Fishing spot", in any `*.toml`
 * spawn file under `content/`) must stand on a tile a player can't walk on (water), checked against
 * the booted server's real map collision. Spots on walkable land are listed in the failure.
 */
class FishingSpotTilesTest {
    @Test
    fun GameTestState.`fishing spots spawn on water`() = runAdvancedGameTest { advanced ->
        val collision = advanced.readOnly.collision
        val spotNames = setOf("fishing spot", "rod fishing spot")
        val spawns = spawnFiles().flatMap(::parseSpawns)
        var checked = 0
        val onLand = mutableListOf<String>()
        for ((file, npc, coords) in spawns) {
            if (npc in exempt || exempt.any { it.endsWith("*") && npc.startsWith(it.dropLast(1)) }) continue
            val id = PlaythroughNames.npcOrNull(npc) ?: continue
            val type = cacheTypes.npcs[id] ?: continue
            if (type.name.lowercase() !in spotNames) continue
            val (level, x, z) = absolute(coords) ?: continue
            checked++
            val flags = collision[x, z, level]
            if (flags and (CollisionFlag.BLOCK_WALK or CollisionFlag.LOC) == 0) {
                onLand += "$npc at $coords ($x, $z, $level) in ${file.name}"
            }
        }
        println("FISHING SPOT TILES: checked $checked spawns, ${onLand.size} on walkable tiles")
        onLand.forEach { println("FISHING SPOT ON LAND: $it") }
        assertTrue(checked > 0) { "No fishing spot spawns found." }
        assertTrue(onLand.isEmpty()) { "Fishing spots on walkable tiles:\n" + onLand.joinToString("\n") }
    }

    // Cache map spawns that sit on walkable collision by design: Lake Molch aerial spots
    // (the bird fishes, the lake surface is flat collision) and the lava/cave fish spots
    // (lava and cave pools are not collision-blocked in the cache). First run: ci 46226148882.
    private val exempt = setOf("fishing_spot_aerial*", "0_42_138_lavafish", "0_45_90_cavefish")

    private data class Spawn(val file: File, val npc: String, val coords: String)

    private fun spawnFiles(): List<File> {
        var dir: File? = File(".").absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) dir = dir.parentFile
        val root = checkNotNull(dir) { "Repo root not found from ${File(".").absolutePath}" }
        return File(root, "content")
            .walkTopDown()
            .filter { it.isFile && it.extension == "toml" && "${File.separator}build${File.separator}" !in it.path }
            .toList()
    }

    private fun parseSpawns(file: File): List<Spawn> {
        val out = mutableListOf<Spawn>()
        var npc: String? = null
        for (raw in file.readLines()) {
            val line = raw.trim()
            when {
                line.startsWith("[") -> npc = null
                line.startsWith("npc") && "=" in line -> npc = line.substringAfter("=").trim().trim('\'', '"')
                line.startsWith("coords") && "=" in line && npc != null ->
                    out += Spawn(file, npc, line.substringAfter("=").trim().trim('\'', '"'))
            }
        }
        return out
    }

    /** "level_mx_mz_lx_lz" -> (level, absolute x, absolute z). */
    private fun absolute(coords: String): Triple<Int, Int, Int>? {
        val parts = coords.split('_').mapNotNull(String::toIntOrNull)
        if (parts.size != 5) return null
        val (level, mx, mz, lx, lz) = parts
        return Triple(level, mx * 64 + lx, mz * 64 + lz)
    }
}
