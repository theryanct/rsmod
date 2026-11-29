package org.rsmod.content.quests.playthrough

import com.google.inject.Guice
import java.io.File
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.type.symbols.name.NameMapping
import org.rsmod.game.entity.npc.NpcWanderRules
import org.rsmod.game.type.npc.NpcTypeBuilder
import org.rsmod.server.shared.module.SymbolModule

/**
 * Every npc `[[spawn]]` (any content toml) of a type in the OSRS Wiki wander import
 * (world-spawns `wander_ranges.tsv`, applied at startup by WikiWanderRanges as [NpcWanderRules]
 * overrides) wanders exactly the Wiki's radius; the hand-set stationary npcs (world-spawns
 * StationaryNpcs: seated npcs such as Iffie, Ryan 2026-11-29, and the Lumber Yard's sawmill
 * operator) stand still. Replaces the seated-anim heuristic this sweep used to apply.
 */
@Execution(ExecutionMode.SAME_THREAD)
class StationaryNpcSweepTest {
    @Test
    fun GameTestState.`world spawns wander as the wiki import says`() = runBasicGameTest {
        val names = Guice.createInjector(SymbolModule).getInstance(NameMapping::class.java)
        val table = wikiTable()
        check(table.isNotEmpty()) { "No rows in $WANDER_TSV under $repoRoot" }
        val problems = mutableListOf<String>()
        val ids = HashMap<String, Int>()
        for ((name, range) in table) {
            val id = names.npcs[name]
            val type = id?.let { cacheTypes.npcs[it] }
            if (id == null || type == null) {
                problems += "$name: not an npc type"
                continue
            }
            // WikiWanderRanges skips these at startup, so the row would silently not apply.
            if (type.wanderRange != NpcTypeBuilder.DEFAULT_WANDER_RANGE) {
                problems += "$name: cache wander ${type.wanderRange} is hand-set (drop the row)"
                continue
            }
            ids[name] = id
            NpcWanderRules.setWanderRange(id, range)
        }
        var checked = 0
        for ((name, _) in spawns()) {
            val id = ids[name] ?: continue
            val type = cacheTypes.npcs.getValue(id)
            val wander = NpcWanderRules.wanderRange(id, type.wanderRange)
            if (wander != table.getValue(name)) problems += "$name: wanders $wander, wiki says ${table[name]}"
            checked++
        }
        for (name in stationaryNames()) {
            val id = names.npcs[name]
            val type = id?.let { cacheTypes.npcs[it] }
            if (id == null || type == null) {
                problems += "$name: not an npc type"
                continue
            }
            val wander = NpcWanderRules.wanderRange(id, type.wanderRange)
            if (wander != 0) problems += "$name: hand-set stationary npc wanders $wander"
        }
        // Back to the cache values: other tests in this JVM keep the wander they ran with before.
        for (id in ids.values) NpcWanderRules.setWanderRange(id, cacheTypes.npcs.getValue(id).wanderRange)
        println("WANDER-SWEEP rows=${table.size} spawns=$checked problems=${problems.size}")
        check(checked > 0) { "No world spawn of an imported type found" }
        check(problems.isEmpty()) { "Wander sweep (${problems.size}):\n" + problems.sorted().joinToString("\n") }
    }

    private fun wikiTable(): Map<String, Int> =
        File(repoRoot, WANDER_TSV)
            .readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .associate { line -> line.split('\t').let { it[0] to it[1].trim().toInt() } }

    /** (npc, coords) of every `[[spawn]]` in a content main resources toml. */
    private fun spawns(): List<Pair<String, String>> =
        File(repoRoot, "content")
            .walkTopDown()
            .filter { it.isFile && it.extension == "toml" && "src${File.separator}main${File.separator}resources" in it.path }
            .flatMap { file -> SPAWN.findAll(file.readText()).map { it.groupValues[1] to it.groupValues[2] } }
            .toList()

    private fun stationaryNames(): List<String> =
        FIND.findAll(File(repoRoot, STATIONARY_KT).readText()).map { it.groupValues[1] }.toList()

    private companion object {
        const val WORLD = "content/areas/misc/world-spawns/src/main"
        const val WANDER_TSV = "$WORLD/resources/org/rsmod/content/areas/misc/worldspawns/wander_ranges.tsv"
        const val STATIONARY_KT = "$WORLD/kotlin/org/rsmod/content/areas/misc/worldspawns/StationaryNpcs.kt"
        val SPAWN = Regex("""npc\s*=\s*'([^']+)'\s*\r?\ncoords\s*=\s*'([^']+)'""")
        val FIND = Regex("""find\("([^"]+)"\)""")

        val repoRoot: File =
            generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                .firstOrNull { File(it, WANDER_TSV).isFile }
                ?: error("No $WANDER_TSV above ${System.getProperty("user.dir")}")
    }
}
