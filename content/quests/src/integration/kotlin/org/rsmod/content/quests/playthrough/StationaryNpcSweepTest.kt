package org.rsmod.content.quests.playthrough

import com.google.inject.Guice
import java.io.File
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.type.symbols.name.NameMapping
import org.rsmod.server.shared.module.SymbolModule

/**
 * Regression (Ryan, 2026-11-29: Iffie walked around in her seated pose): every npc that
 * world-spawns places and whose ready anim is a sitting pose must have wander range 0
 * (StationaryNpcs in world-spawns sets it).
 */
@Execution(ExecutionMode.SAME_THREAD)
class StationaryNpcSweepTest {
    @Test
    fun GameTestState.`seated npcs never wander`() = runBasicGameTest {
        val names = Guice.createInjector(SymbolModule).getInstance(NameMapping::class.java)
        val seqNames = names.seqs.entries.associate { (name, id) -> id to name }
        val spawned = spawnedNpcNames()
        check(spawned.isNotEmpty()) { "No world-spawns read under $repoRoot" }
        val moving =
            spawned
                .mapNotNull { name ->
                    val id = names.npcs[name] ?: return@mapNotNull null
                    val type = cacheTypes.npcs[id] ?: return@mapNotNull null
                    val seq = seqNames[type.readyAnim] ?: return@mapNotNull null
                    if (SEATED.containsMatchIn(seq) && type.wanderRange > 0) {
                        "$name (ready $seq, wander ${type.wanderRange})"
                    } else {
                        null
                    }
                }
                .sorted()
        println("SEATED-SWEEP ${moving.size}\n" + moving.joinToString("\n"))
        check(moving.isEmpty()) { "Seated npcs that wander (${moving.size}):\n" + moving.joinToString("\n") }
    }

    private fun spawnedNpcNames(): Set<String> =
        File(repoRoot, WORLD_RES)
            .walkTopDown()
            .filter { it.isFile && it.extension == "toml" }
            .flatMap { file -> file.readLines().mapNotNull { NPC.find(it)?.groupValues?.get(1) } }
            .toSet()

    private companion object {
        const val WORLD_RES = "content/areas/misc/world-spawns/src/main/resources"
        val NPC = Regex("""^npc\s*=\s*'([^']+)'""")
        /** A sitting pose word at the start of a `_` part ("digsite" is not one). */
        val SEATED =
            Regex("(^|_)(sit|sits|sitting|seated|chair|bench|stool|throne)", RegexOption.IGNORE_CASE)

        val repoRoot: File =
            generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                .firstOrNull { File(it, WORLD_RES).isDirectory }
                ?: error("No $WORLD_RES above ${System.getProperty("user.dir")}")
    }
}
