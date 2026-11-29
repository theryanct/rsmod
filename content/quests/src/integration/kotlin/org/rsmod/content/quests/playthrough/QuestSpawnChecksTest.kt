package org.rsmod.content.quests.playthrough

import java.io.File
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Spawn regressions (Ryan's finds):
 * - Gertrude's cat was spawned twice: a quest spawn on the Lumber Yard's upper floor and a
 *   world-spawns copy on the ground floor (the Wiki infobox map has no plane). Exactly one spawn,
 *   and it must be walkable from the lumber mill ladder's top.
 * - No quest npc may also be spawned by world-spawns at (about) the same tile on any plane.
 */
@Execution(ExecutionMode.SAME_THREAD)
class QuestSpawnChecksTest {
    @Test
    fun GameTestState.`gertrudes cat is reachable from the mill ladder`() = runBasicGameTest {
        val spawn = questSpawns().single { it.npc == "gertrudescat" }.coords
        val starts =
            listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)
                .map { (dx, dz) -> LADDER_TOP.translate(dx, dz) }
                .filter { walkable(it) }
        val routes = RouteFinding(collision)
        val reached =
            starts.any { start ->
                val route =
                    routes.findRoute(
                        level = start.level,
                        srcX = start.x,
                        srcZ = start.z,
                        destX = spawn.x,
                        destZ = spawn.z,
                        moveNear = false,
                    )
                route.success && !route.alternative
            }
        if (!reached) {
            println("CAT-DUMP spawn=$spawn starts=$starts")
            println(dump(LADDER_TOP.level))
        }
        check(reached) { "Gertrude's cat at $spawn unreachable from $LADDER_TOP" }
    }

    @Test
    fun `no quest npc is also spawned by world-spawns`() {
        val world = worldSpawns()
        val dups =
            questSpawns().flatMap { q ->
                world
                    .filter { w ->
                        w.npc == q.npc &&
                            q.npc !in KNOWN_DUPLICATES &&
                            kotlin.math.abs(w.coords.x - q.coords.x) <= 2 &&
                            kotlin.math.abs(w.coords.z - q.coords.z) <= 2
                    }
                    .map { w -> "${q.npc}: quest ${q.coords} + world ${w.coords} (${w.file})" }
            }
        check(dups.isEmpty()) { "Quest npcs also in world-spawns:\n" + dups.joinToString("\n") }
    }

    private fun GameTestState.walkable(at: CoordGrid): Boolean =
        collision.isZoneAllocated(at.x, at.z, at.level) &&
            (collision[at.x, at.z, at.level] and BLOCKED) == 0

    /** Collision flags around the Lumber Yard: '.' free, '#' blocked, '+' walls, 'L' ladder top. */
    private fun GameTestState.dump(level: Int): String = buildString {
        for (z in LADDER_TOP.z + 6 downTo LADDER_TOP.z - 10) {
            append(z).append(' ')
            for (x in LADDER_TOP.x - 8..LADDER_TOP.x + 8) {
                val at = CoordGrid(x, z, level)
                val alloc = collision.isZoneAllocated(x, z, level)
                val flags = if (alloc) collision[x, z, level] else -1
                append(
                    when {
                        at == LADDER_TOP -> 'L'
                        flags == -1 -> '?'
                        flags and BLOCKED != 0 -> '#'
                        flags != 0 -> '+'
                        else -> '.'
                    }
                )
            }
            append('\n')
        }
    }

    private data class Spawn(val npc: String, val coords: CoordGrid, val file: String)

    private fun questSpawns(): List<Spawn> =
        File(repoRoot, QUEST_RES)
            .walkTopDown()
            .filter { it.isFile && it.name.startsWith("npcs") && it.extension == "toml" }
            .flatMap(::parse)
            .toList()
            .also { check(it.isNotEmpty()) { "No spawns read under $repoRoot" } }

    private fun worldSpawns(): List<Spawn> =
        File(repoRoot, WORLD_RES)
            .walkTopDown()
            .filter { it.isFile && it.extension == "toml" }
            .flatMap(::parse)
            .toList()
            .also { check(it.isNotEmpty()) { "No spawns read under $repoRoot" } }

    private fun parse(file: File): List<Spawn> {
        val out = ArrayList<Spawn>()
        var npc: String? = null
        for (line in file.readLines()) {
            NPC.find(line)?.let { npc = it.groupValues[1] }
            val c = COORDS.find(line) ?: continue
            val name = npc ?: continue
            val (level, mx, mz, lx, lz) = c.destructured
            val x = mx.toInt() * 64 + lx.toInt()
            val z = mz.toInt() * 64 + lz.toInt()
            out += Spawn(name, CoordGrid(x, z, level.toInt()), file.name)
            npc = null
        }
        return out
    }

    private companion object {
        /** The lumber mill ladder (3310, 3509): Climb-up lands on the same tile one level up. */
        val LADDER_TOP = CoordGrid(3310, 3509, 1)

        const val BLOCKED = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK

        const val QUEST_RES = "content/quests/src/main/resources/org/rsmod/content/quests"
        const val WORLD_RES = "content/areas/misc/world-spawns/src/main/resources"

        /** The checkout root (the test's working dir is the module dir or the root). */
        val repoRoot: File =
            generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                .firstOrNull { File(it, QUEST_RES).isDirectory }
                ?: error("No $QUEST_RES above ${System.getProperty("user.dir")}")

        val NPC = Regex("""^npc\s*=\s*'([^']+)'""")
        val COORDS = Regex("""^coords\s*=\s*'(\d+)_(\d+)_(\d+)_(\d+)_(\d+)'""")

        /**
         * Pre-existing quest/world-spawns overlaps, reported to their owners (2026-11-29); remove
         * each name once its extra spawn is fixed.
         */
        val KNOWN_DUPLICATES =
            setOf(
                "corscurs_thief_sick",
                "corscurs_cabinboy_sick",
                "corscurs_cook_sick",
                "bailey",
                "carnillean_wife",
            )
    }
}
