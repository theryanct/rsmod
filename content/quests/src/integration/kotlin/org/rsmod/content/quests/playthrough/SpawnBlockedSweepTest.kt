package org.rsmod.content.quests.playthrough

import com.google.inject.Guice
import java.io.File
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.type.symbols.name.NameMapping
import org.rsmod.routefinder.flag.CollisionFlag
import org.rsmod.routefinder.reach.ReachStrategy
import org.rsmod.server.shared.module.SymbolModule

/**
 * Regression (skilling runners, 2026-11-29: Aretha inside the Soul Altar, Captain Bleemadge inside
 * his glider, so neither could be talked to): no toml npc spawn may stand on a loc tile with no free neighbour that can reach it.
 * Each hit names the nearest walkable tile so the fix is one coords edit (check it against the
 * Wiki map before using it).
 */
@Execution(ExecutionMode.SAME_THREAD)
class SpawnBlockedSweepTest {
    @Test
    fun GameTestState.`no npc spawns inside a loc`() = runBasicGameTest {
        val names = Guice.createInjector(SymbolModule).getInstance(NameMapping::class.java)
        val spawns = spawns()
        var onLoc = 0
        // Unreachable in OSRS too (water creatures, caged npcs...): npc<TAB>coords<TAB>reason.
        val allowed =
            File(repoRoot, ALLOWLIST).takeIf { it.isFile }?.readLines()
                ?.filter { it.isNotBlank() && !it.startsWith("#") }
                ?.map { it.split('\t').take(2).joinToString("\t") }
                ?.toSet() ?: emptySet()
        check(spawns.isNotEmpty()) { "No npc spawns read under $repoRoot" }
        val blocked =
            spawns
                .mapNotNull { spawn ->
                    if ("${spawn.npc}\t${spawn.coords}" in allowed) return@mapNotNull null
                    val id = names.npcs[spawn.npc] ?: return@mapNotNull null
                    val size = cacheTypes.npcs[id]?.size ?: 1
                    if (!collision.isZoneAllocated(spawn.x, spawn.z, spawn.level)) return@mapNotNull null
                    val inside =
                        (0 until size).any { dx -> (0 until size).any { dz -> blocked(spawn.x + dx, spawn.z + dz, spawn.level) } }
                    if (!inside) return@mapNotNull null
                    onLoc++
                    // Standing on a counter/decor tile is fine while a neighbour can still talk to
                    // it; only a spawn nobody can reach is a bug (Aretha in the altar).
                    if (talkable(spawn.x, spawn.z, spawn.level, size)) return@mapNotNull null
                    val free = nearestFree(spawn.x, spawn.z, spawn.level, size)
                    "${spawn.file}\t${spawn.npc}\t${spawn.coords}\t" +
                        "flags=0x%08x".format(collision[spawn.x, spawn.z, spawn.level].toLong() and 0xffffffffL) +
                        "\tnearest_free=" + (free?.let { (x, z) -> coordsOf(spawn.level, x, z) } ?: "none")
                }
                .sorted()
        println("SPAWN-BLOCKED ${blocked.size} (on a loc tile: $onLoc)\n" + blocked.joinToString("\n"))
        check(blocked.isEmpty()) {
            "Npc spawns inside a loc (${blocked.size}; file, npc, coords, flags, nearest free):\n" +
                blocked.joinToString("\n")
        }
    }

    /**
     * REPORT-ONLY (2026-12-06, Ryan: npcs on the water, Murphy then the Musa Point customs officer):
     * spawns on a BLOCK_WALK (water/void) tile, which [`no npc spawns inside a loc`] skips, plus the
     * booted map's collision around the reported docks. Grid: `#` BLOCK_WALK, `L` loc, `.` open,
     * `O` the spawn, `?` no zone.
     */
    @Test
    fun GameTestState.`report npc spawns on water and the dock collision`() = runBasicGameTest {
        val names = Guice.createInjector(SymbolModule).getInstance(NameMapping::class.java)
        val onWater =
            spawns()
                .mapNotNull { spawn ->
                    val id = names.npcs[spawn.npc] ?: return@mapNotNull null
                    val type = cacheTypes.npcs[id] ?: return@mapNotNull null
                    if (!collision.isZoneAllocated(spawn.x, spawn.z, spawn.level)) return@mapNotNull null
                    if ((collision[spawn.x, spawn.z, spawn.level] and CollisionFlag.BLOCK_WALK) == 0) return@mapNotNull null
                    val ops = type.op.filterNotNull().joinToString("/")
                    "${spawn.file}\t${spawn.npc}\t${spawn.coords}\twander=${type.wanderRange}\tops=$ops"
                }
                .sorted()
        val report = StringBuilder("SPAWN-ON-WATER ${onWater.size}\n" + onWater.joinToString("\n") + "\n")
        for ((label, x, z) in listOf(Triple("customs_officer Musa Point", 2950, 3151), Triple("murphy pier", 2667, 3163))) {
            val rows = (z + 8 downTo z - 8).map { tz ->
                "$tz " + (x - 12..x + 12).joinToString("") { tx ->
                    when {
                        tx == x && tz == z -> "O"
                        !collision.isZoneAllocated(tx, tz, 0) -> "?"
                        (collision[tx, tz, 0] and CollisionFlag.BLOCK_WALK) != 0 -> "#"
                        (collision[tx, tz, 0] and CollisionFlag.LOC) != 0 -> "L"
                        else -> "."
                    }
                }
            }
            report.append("DOCK-COLLISION $label (x ${x - 12}..${x + 12})\n" + rows.joinToString("\n") + "\n")
        }
        println(report)
        // CI keeps .data/quest-check (the quest-check artifact); gradle hides test stdout.
        File(repoRoot, ".data/quest-check").mkdirs()
        File(repoRoot, ".data/quest-check/spawn_on_water.txt").writeText(report.toString())
        // DIAGNOSIS ONLY (drop before merge): gradle hides stdout, so surface the report as the failure.
        check(System.getenv("CI") == null) { report.toString() }
    }

    /** A loc on the tile (not plain BLOCK_WALK: fishing spots and the like stand on water). */
    private fun GameTestState.blocked(x: Int, z: Int, level: Int): Boolean =
        (collision[x, z, level] and CollisionFlag.LOC) != 0

    /** Some free tile beside the footprint (no corners) from which the npc reach check passes. */
    private fun GameTestState.talkable(x: Int, z: Int, level: Int, size: Int): Boolean {
        val ring =
            (0 until size).flatMap { i ->
                listOf(x + i to z - 1, x + i to z + size, x - 1 to z + i, x + size to z + i)
            }
        return ring.any { (tx, tz) ->
            collision.isZoneAllocated(tx, tz, level) &&
                (collision[tx, tz, level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK)) == 0 &&
                ReachStrategy.reached(
                    flags = collision,
                    level = level,
                    srcX = tx,
                    srcZ = tz,
                    destX = x,
                    destZ = z,
                    destWidth = size,
                    destLength = size,
                    srcSize = 1,
                    locShape = -2,
                )
        }
    }

    private fun GameTestState.nearestFree(x: Int, z: Int, level: Int, size: Int): Pair<Int, Int>? {
        for (r in 1..MAX_RELOCATE) {
            for (dx in -r..r) {
                for (dz in -r..r) {
                    if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dz)) != r) continue
                    val tx = x + dx
                    val tz = z + dz
                    if (!collision.isZoneAllocated(tx, tz, level)) continue
                    // Walkable (no loc, no water/void) and talkable from a neighbour.
                    val free =
                        (0 until size).all { a ->
                            (0 until size).all { b ->
                                (collision[tx + a, tz + b, level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK)) == 0
                            }
                        }
                    if (free && talkable(tx, tz, level, size)) return tx to tz
                }
            }
        }
        return null
    }

    private data class Spawn(val file: String, val npc: String, val coords: String, val level: Int, val x: Int, val z: Int)

    private fun spawns(): List<Spawn> {
        val out = ArrayList<Spawn>()
        File(repoRoot, "content")
            .walkTopDown()
            .filter { it.isFile && it.extension == "toml" && "/build/" !in it.invariantSeparatorsPath }
            .forEach { file ->
                var npc: String? = null
                for (line in file.readLines()) {
                    if (line.startsWith("[[")) npc = null
                    NPC.find(line)?.let { npc = it.groupValues[1] }
                    val coords = COORDS.find(line)?.groupValues?.get(1) ?: continue
                    val name = npc ?: continue
                    val p = coords.split('_').mapNotNull { it.toIntOrNull() }
                    if (p.size != 5) continue
                    out += Spawn(file.name, name, coords, p[0], p[1] * 64 + p[3], p[2] * 64 + p[4])
                }
            }
        return out
    }

    private fun coordsOf(level: Int, x: Int, z: Int): String = "${level}_${x / 64}_${z / 64}_${x % 64}_${z % 64}"

    private companion object {
        const val MAX_RELOCATE = 6
        const val ALLOWLIST = "content/quests/src/integration/resources/spawn-blocked-allowlist.tsv"
        val NPC = Regex("""^npc\s*=\s*'([^']+)'""")
        val COORDS = Regex("""^coords\s*=\s*'([^']+)'""")

        val repoRoot: File =
            generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                .firstOrNull { File(it, "content/areas").isDirectory }
                ?: error("No content/areas above ${System.getProperty("user.dir")}")
    }
}
