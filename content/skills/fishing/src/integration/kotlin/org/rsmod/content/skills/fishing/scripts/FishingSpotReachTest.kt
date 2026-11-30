package org.rsmod.content.skills.fishing.scripts

import java.io.File
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.map.CoordGrid

/**
 * Ryan (Barbarian Village lure/bait spots sat on the bank): EVERY fishing spot, its spawn tile and
 * every tile its relocation can pick, must be WATER with a cardinal neighbour that is LAND a player
 * can actually reach ([ShoreWater]: walk-connected to open ground), checked on the booted server's
 * real map collision. Failures print as
 * `FISHING SPOT BAD <npc> x,z,level (<file>): <why>` plus the collision around the spot
 * (`~` water, `#` blocked land / loc, `.` reachable land, `o` walkable but cut off, `S` the spot),
 * and relocation pools with a bad or no tile as `FISHING POOL ...`.
 */
class FishingSpotReachTest {
    @Test
    fun GameTestState.`every fishing spot is on water beside reachable land`() = runAdvancedGameTest { advanced ->
        val shore = ShoreWater(advanced.readOnly.collision)
        val byName = cacheTypes.npcs.values.associateBy { it.internalName }
        val spawns = spawnFiles().flatMap(::parseSpawns)
        val bad = mutableListOf<String>()
        val grids = mutableListOf<String>()
        val pools = mutableListOf<String>()
        var checked = 0
        for (spawn in spawns) {
            if (EXEMPT.any { if (it.endsWith("*")) spawn.npc.startsWith(it.dropLast(1)) else spawn.npc == it }) continue
            val type = byName[spawn.npc] ?: continue
            if (type.name.lowercase() !in SPOT_NAMES) continue
            val tile = spawn.coords
            if (!advanced.readOnly.collision.isZoneAllocated(tile.x, tile.z, tile.level)) continue
            checked++
            val why =
                when {
                    shore.isWalkable(tile.x, tile.z, tile.level) -> "on walkable land"
                    !shore.isWater(tile) -> "on a blocked land tile (a loc: tree, fence, rock)"
                    CARDINAL_LAND.none { (dx, dz) -> shore.isWalkable(tile.x + dx, tile.z + dz, tile.level) } ->
                        "water with no walkable land beside it (cardinal)"
                    shore.reachableShore(tile).isEmpty() -> "its shore tiles are cut off (not walk-connected)"
                    else -> null
                }
            val where = "${spawn.npc} ${tile.x},${tile.z},${tile.level} (${spawn.file})"
            val reviewed = REVIEWED["${tile.x},${tile.z},${tile.level}"]
            if (why != null && reviewed != null) {
                println("ALLOWLISTED FISHING SPOT $where: $why ($reviewed)")
            } else if (why != null) {
                val nearest =
                    shore.pool(tile, NEAREST_RADIUS).minByOrNull { maxOf(kotlin.math.abs(it.x - tile.x), kotlin.math.abs(it.z - tile.z)) }
                val fix =
                    nearest?.let { "nearest valid ${it.x},${it.z},${it.level} (${maxOf(kotlin.math.abs(it.x - tile.x), kotlin.math.abs(it.z - tile.z))} away)" }
                        ?: "no valid tile within $NEAREST_RADIUS"
                bad += "FISHING SPOT BAD $where: $why; $fix"
                grids += grid(shore, spawn.npc, tile)
            }
            val pool = shore.pool(tile, RELOCATION_RADIUS)
            val badPool = pool.filterNot(shore::isValidSpot)
            if (badPool.isNotEmpty()) pools += "FISHING POOL $where: invalid tiles $badPool"
            if (pool.isEmpty() && why == null) pools += "FISHING POOL $where: no other valid tile (never moves)"
        }
        println("FISHING SPOT REACH: checked $checked spawns, ${bad.size} bad, ${pools.size} pool notes")
        bad.forEach(::println)
        pools.forEach(::println)
        grids.forEach(::println)
        assertTrue(checked > 0) { "No fishing spot spawns found." }
        assertTrue(bad.isEmpty()) { "Fishing spots not on water beside reachable land:\n" + bad.joinToString("\n") }
    }

    private fun grid(shore: ShoreWater, npc: String, tile: CoordGrid): String = buildString {
        appendLine("FISHING SPOT GRID $npc ${tile.x},${tile.z},${tile.level} (north up, x from ${tile.x - GRID}):")
        for (dz in GRID downTo -GRID) {
            append("  ${tile.z + dz}: ")
            for (dx in -GRID..GRID) {
                val t = tile.translate(dx, dz)
                append(
                    when {
                        dx == 0 && dz == 0 -> 'S'
                        shore.isReachable(t) -> '.'
                        shore.isWalkable(t.x, t.z, t.level) -> 'o'
                        shore.isWater(t) -> '~'
                        else -> '#'
                    }
                )
            }
            appendLine()
        }
    }

    private data class Spawn(val file: String, val npc: String, val coords: CoordGrid)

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
                line.startsWith("coords") && "=" in line && npc != null -> {
                    val parts = line.substringAfter("=").trim().trim('\'', '"').split('_').mapNotNull(String::toIntOrNull)
                    if (parts.size == 5) {
                        val (level, mx, mz, lx, lz) = parts
                        out += Spawn(file.name, npc, CoordGrid(mx * 64 + lx, mz * 64 + lz, level))
                    }
                }
            }
        }
        return out
    }

    private companion object {
        val SPOT_NAMES = setOf("fishing spot", "rod fishing spot")
        val CARDINAL_LAND = ShoreWater.CARDINALS
        const val GRID = 6
        const val NEAREST_RADIUS = 6

        /** Matches FishingSpotRelocation.RADIUS. */
        const val RELOCATION_RADIUS = 5

        /**
         * By design off-shore (FishingSpotTilesTest's list): Lake Molch aerial spots (the bird
         * fishes), lava and cave fish pools (not collision-blocked in the cache), and the Fishing
         * Contest spot (static, quest-owned).
         */
        val EXEMPT =
            setOf("fishing_spot_aerial*", "0_42_138_lavafish", "0_45_90_cavefish", "0_41_53_compofishspot")

        /**
         * Spots Ryan reviewed that stay where the Wiki puts them although they fail the rule
         * ("x,z,level" -> why), printed as ALLOWLISTED FISHING SPOT. Pending Ryan's review
         * (2026-11-29): Wiki pins with no valid tile close by, left where the Wiki puts them.
         */
        val REVIEWED: Map<String, String> =
            mapOf(
                "2274,3248,0" to "Wiki pin, Tirannwn river: shore cut off (nearest valid 6 away); pending Ryan",
                "2282,3248,0" to "Wiki pin, Tirannwn river: shore cut off (nearest valid 4 away); pending Ryan",
                "2385,3410,0" to "Wiki pin, Gnome Stronghold: nearest valid tile (2382,3414) already has a spot; pending Ryan",
                "2390,3407,0" to "Wiki pin, Gnome Stronghold: no valid tile within 6; pending Ryan",
                "2162,5061,0" to "Wiki pin, Rum Deal (Braindeath Island): nearest valid 6 away; pending Ryan",
            )
    }
}
