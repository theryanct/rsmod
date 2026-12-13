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
 * Regression (Ryan, 2026-11-29: a Local Gnome spawned on King Bolren's tile, so the click went to
 * the wrong npc while the playthrough runner, which spawned whatever it was told, passed): no two
 * world npc spawns may share a tile when one of them is quest-bound, i.e. its type (or a variant
 * of its multinpc) has a quest's Talk-to. Quest-bound types are read from the quest sources
 * (onNpcOpLabel "Talk-to", onOpNpc1, QuestTalk register/default, forwardBase), the refs resolved
 * through their NpcReferences objects. Known stacks: [ALLOWLIST].
 */
@Execution(ExecutionMode.SAME_THREAD)
class NpcSpawnStackSweepTest {
    @Test
    fun GameTestState.`no quest npc shares its spawn tile`() = runBasicGameTest {
        val names = Guice.createInjector(SymbolModule).getInstance(NameMapping::class.java)
        val boundIds = questBoundNpcs().mapNotNull { names.npcs[it] }.toSet()
        check(boundIds.isNotEmpty()) { "No quest-bound npcs read under ${WorldNpcSpawns.repoRoot}" }
        fun questBound(npc: String): Boolean {
            val id = names.npcs[npc] ?: return false
            if (id in boundIds) return true
            val type = cacheTypes.npcs[id] ?: return false
            return type.multiNpcDefault in boundIds ||
                type.multiNpc.any { (it.toInt() and 0xFFFF) in boundIds }
        }
        val allowed =
            File(WorldNpcSpawns.repoRoot, ALLOWLIST).takeIf { it.isFile }?.readLines()
                ?.filter { it.isNotBlank() && !it.startsWith("#") }
                ?.map { it.split('\t').take(2).joinToString("\t") }
                ?.toSet() ?: emptySet()
        val spawns = WorldNpcSpawns.all
        check(spawns.isNotEmpty()) { "No npc spawns read under ${WorldNpcSpawns.repoRoot}" }
        val stacks =
            spawns
                .groupBy { it.coords }
                .filterValues { group -> group.size > 1 && group.any { questBound(it.npc) } }
                .map { (coords, group) ->
                    val key = "${tomlCoords(coords)}\t${group.map { it.npc }.sorted().joinToString(",")}"
                    key to group
                }
        val hits =
            stacks
                .filter { (key, _) -> key !in allowed }
                .map { (key, group) ->
                    "$key\t" +
                        group.joinToString(", ") { s ->
                            "${s.npc}${if (questBound(s.npc)) " (quest)" else ""} in ${s.file}"
                        }
                }
                .sorted()
        // An allowlisted stack that is gone should leave the file.
        val stale = allowed - stacks.map { it.first }.toSet()
        println(
            "NPC-SPAWN-STACK ${hits.size} (allowlisted ${allowed.size}, stale ${stale.size})\n" +
                hits.joinToString("\n") +
                stale.sorted().joinToString("") { "\nNPC-SPAWN-STACK stale row (remove from $ALLOWLIST): $it" }
        )
        check(hits.isEmpty() && stale.isEmpty()) {
            "World npc spawns stacked on a quest npc's tile (${hits.size}; coords, npcs, files): " +
                "move one to its Wiki map tile. Stale allowlist rows: ${stale.size}\n" + hits.joinToString("\n") +
                stale.sorted().joinToString("") { "\nstale: $it" }
        }
    }

    /**
     * No two always-visible npcs share a spawn tile: a click goes to whichever the client picks. A
     * type is always visible when it is not a multinpc (no varbit/varp picks its form) and has
     * models; a multinpc's form follows quest state, so a stack with one is a state variant (only one
     * shown at a time). Stacks still in [DOUBLE_VISIBLE_BASELINE] are world-spawn rows on one Wiki
     * area pin, to be spread within the Wiki area; the file only shrinks.
     */
    @Test
    fun GameTestState.`no two always-visible npcs share a spawn tile`() = runBasicGameTest {
        val names = Guice.createInjector(SymbolModule).getInstance(NameMapping::class.java)
        fun alwaysVisible(npc: String): Boolean {
            val id = names.npcs[npc] ?: error("npc spawn of unknown npc $npc")
            val type = cacheTypes.npcs[id] ?: error("npc spawn of $npc ($id): not in the cache")
            return type.multiNpc.isEmpty() && type.multiNpcDefault <= 0 && type.models.isNotEmpty()
        }
        val baseline =
            File(WorldNpcSpawns.repoRoot, DOUBLE_VISIBLE_BASELINE).takeIf { it.isFile }?.readLines()
                ?.filter { it.isNotBlank() && !it.startsWith("#") }
                ?.map { it.split('\t').take(2).joinToString("\t") }
                ?.toSet() ?: emptySet()
        val spawns = WorldNpcSpawns.all
        check(spawns.size > 10_000) { "only ${spawns.size} npc spawns read under ${WorldNpcSpawns.repoRoot}" }
        val stacks =
            spawns
                .groupBy { it.coords }
                .mapNotNull { (coords, group) ->
                    val visible = group.filter { alwaysVisible(it.npc) }
                    if (visible.size < 2) return@mapNotNull null
                    "${tomlCoords(coords)}\t${visible.map { it.npc }.sorted().joinToString(",")}" to visible
                }
        val hits =
            stacks
                .filter { (key, _) -> key !in baseline }
                .map { (key, group) -> "$key\t" + group.joinToString(", ") { "${it.npc} in ${it.file}" } }
                .sorted()
        val stale = baseline - stacks.map { it.first }.toSet()
        println(
            "NPC-DOUBLE-VISIBLE ${hits.size} (baseline ${baseline.size}, stale ${stale.size})\n" + hits.joinToString("\n") +
                stale.sorted().joinToString("") { "\nNPC-DOUBLE-VISIBLE stale row (remove from $DOUBLE_VISIBLE_BASELINE): $it" }
        )
        check(hits.isEmpty() && stale.isEmpty()) {
            "Always-visible npcs stacked on one spawn tile (${hits.size}; coords, npcs, files): spread one within its " +
                "Wiki area (nearest free walkable tile to the pin centre, ties by x then z), or drop a duplicate. " +
                "Stale baseline rows: ${stale.size}\n" + hits.joinToString("\n") + stale.sorted().joinToString("") { "\nstale: $it" }
        }
    }

    /** Sym names of the npcs the quests bind a Talk-to on. */
    private fun questBoundNpcs(): Set<String> {
        val root = WorldNpcSpawns.repoRoot
        val refs = HashMap<String, MutableSet<String>>()
        listOf("api", "content")
            .map { File(root, it) }
            .flatMap { dir -> dir.walkTopDown().filter { it.isFile && it.extension == "kt" && "/build/" !in it.invariantSeparatorsPath } }
            .forEach { file ->
                var owner: String? = null
                for (line in file.readLines()) {
                    val obj = REFS_OBJECT.find(line)
                    if (obj != null) {
                        owner = obj.groupValues[1]
                        continue
                    }
                    if (OTHER_DECL.containsMatchIn(line)) owner = null
                    val ref = owner ?: continue
                    FIND.find(line)?.let { m ->
                        refs.getOrPut("$ref.${m.groupValues[1]}") { HashSet() } += m.groupValues[2]
                    }
                }
            }
        val bound = HashSet<String>()
        File(root, "content/quests/src/main/kotlin")
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val text = file.readText()
                for (m in OP_LABEL.findAll(text)) {
                    if (!m.groupValues[2].contains("talk-to", ignoreCase = true)) continue
                    refs[m.groupValues[1]]?.let(bound::addAll)
                }
                for (pattern in listOf(OP_NPC1, QUEST_TALK, FORWARD_BASE)) {
                    for (m in pattern.findAll(text)) refs[m.groupValues[1]]?.let(bound::addAll)
                }
            }
        return bound
    }

    private fun tomlCoords(c: org.rsmod.map.CoordGrid): String =
        "${c.level}_${c.x / 64}_${c.z / 64}_${c.x % 64}_${c.z % 64}"

    private companion object {
        const val ALLOWLIST = "content/quests/src/integration/resources/npc-spawn-stack-allowlist.tsv"
        const val DOUBLE_VISIBLE_BASELINE = "content/quests/src/integration/resources/npc-spawn-double-visible-baseline.tsv"
        val REFS_OBJECT = Regex("""object\s+(\w+)\s*:\s*NpcReferences\(""")
        val OTHER_DECL = Regex("""^(internal |private |public )?(object|class) """)
        val FIND = Regex("""val\s+(\w+)\s*=\s*find\("([^"]+)"""")
        val OP_LABEL = Regex("""onNpcOpLabel\(\s*\w+\s*,\s*([\w.]+)\s*,\s*"([^"]*)"""")
        val OP_NPC1 = Regex("""onOpNpc1\(\s*([\w.]+)\s*\)""")
        val QUEST_TALK = Regex("""\b(?:register|default)\(\s*npcTypes\s*,\s*([\w.]+)""")
        val FORWARD_BASE = Regex("""forwardBase\(\s*\w+\s*,\s*([\w.]+)""")
    }
}
