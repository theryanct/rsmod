package org.rsmod.content.areas.misc.worldspawns

import com.google.inject.Guice
import com.google.inject.Injector
import io.github.classgraph.ClassGraph
import jakarta.inject.Inject
import java.io.File
import java.lang.reflect.Modifier
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.events.interact.NpcEvents
import org.rsmod.api.player.events.interact.NpcTEvents
import org.rsmod.api.player.events.interact.NpcUDefaultEvents
import org.rsmod.api.player.events.interact.NpcUEvents
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.type.symbols.name.NameMapping
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.plugin.scripts.startupWithTier
import org.rsmod.server.shared.module.SymbolModule

/**
 * Regression (Ryan, 2026-11-29: Lanthus was not in the Castle Wars lobby; team-rewards bound his
 * Trade but no toml ever spawned him): every npc type a content script binds a player op on
 * (Op1-5 / Ap1-5, use-item OpU, spell-on OpT: shops, reward npcs, quest givers, tutors) has at
 * least one world `[[spawn]]` (any content toml) of that type or of a multinpc base that can show
 * it (the op events key on the visible child, see NpcInteractions.opTrigger).
 *
 * Runtime, not a source regex: every PluginScript on the classpath (server/shared pulls in all
 * content) is started on one test event bus, so table-driven binders (team-rewards' rewards.tsv,
 * generic shops) count. Scripts that cannot be built in the test injector are listed, not failed.
 *
 * Cache-scan binders (GENERIC tier, or a script binding more than [BULK] types: bankers,
 * pickpocket, fishing spots) are reported but never fail. Script-spawned npcs (quest temps,
 * cutscenes, followers) and npcs another session still owes go in [ALLOWLIST] with a reason.
 * Full report: `.data/integ/world-bound-npcs.tsv` (uploaded in integ-report).
 */
@Execution(ExecutionMode.SAME_THREAD)
class WorldBoundNpcSpawnsTest {
    class Deps @Inject constructor(val injector: Injector)

    @Test
    fun GameTestState.`every op-bound npc is world-spawned`() = runInjectedGameTest(Deps::class) { deps ->
        val names: NameMapping = Guice.createInjector(SymbolModule).getInstance(NameMapping::class.java)
        val nameOf = HashMap<Int, String>().apply { names.npcs.forEach { (n, id) -> putIfAbsent(id, n) } }
        val context = deps.injector.getInstance(ScriptContext::class.java)
        val failedScripts = ArrayList<String>()
        val classes = pluginScripts()
        check(classes.isNotEmpty()) { "No PluginScript classes on the classpath" }
        for (clazz in classes) {
            try {
                deps.injector.getInstance(clazz).startupWithTier(context)
            } catch (t: Throwable) {
                failedScripts += "${clazz.name}\t${(t.cause ?: t).javaClass.simpleName}: ${firstLine(t.cause ?: t)}"
            }
        }
        val bus = context.eventBus

        // npc type id -> (event label -> owner)
        val bound = HashMap<Int, MutableMap<String, String>>()
        fun add(id: Int, label: String, owner: String) {
            bound.getOrPut(id) { LinkedHashMap() }.putIfAbsent(label, owner)
        }
        for ((label, type) in TYPE_KEYED) bus.boundKeys(type).forEach { (key, owner) -> add(key.toInt(), label, owner) }
        for ((label, type) in HIGH_KEYED) bus.boundKeys(type).forEach { (key, owner) -> add((key ushr 32).toInt(), label, owner) }

        val spawns = readSpawns()
        check(spawns.isNotEmpty()) { "No npc spawns read under $repoRoot" }
        val spawnedIds: Set<Int> = spawns.mapNotNull { names.npcs[it] }.toSet()
        // Every type a spawned npc can show: itself, its multinpc children and default.
        val showable: MutableSet<Int> = HashSet()
        for (id in spawnedIds) {
            showable.add(id)
            val type = cacheTypes.npcs[id] ?: continue
            for (child in type.multiNpc) showable.add(child.toInt() and 0xFFFF)
            if (type.multiNpcDefault > 0) showable.add(type.multiNpcDefault)
        }

        val typesPerOwner = HashMap<String, MutableSet<Int>>()
        for ((id, events) in bound) for (owner in events.values) typesPerOwner.getOrPut(owner) { HashSet() } += id
        val allowed = readAllowlist()
        val scriptSpawned = readList(RUNTIME_SPAWNED)

        val rows = ArrayList<String>()
        var hits = 0
        var bulk = 0
        var listed = 0
        val hitLines = ArrayList<String>()
        for ((id, events) in bound.toSortedMap()) {
            if (id in showable) continue
            val name = nameOf[id] ?: "#$id"
            val type = cacheTypes.npcs[id]
            val owners = events.values.toSet()
            val bulkOwner = owners.all { isBulk(it, typesPerOwner) }
            val bucket = owners.map(::bucket).distinct().sorted().joinToString(",")
            val reason = allowed[name] ?: if (name in scriptSpawned) "script-spawned (tools/wiki-spawns/runtime_spawned_npcs.txt)" else null
            val status =
                when {
                    reason != null -> "allowlisted".also { listed++ }
                    bulkOwner -> "bulk".also { bulk++ }
                    else -> "UNSPAWNED".also { hits++ }
                }
            val evs = events.keys.joinToString(",")
            val row = "$status\t$bucket\t$name\t$id\t${type?.name ?: ""}\t$evs\t${owners.joinToString(",")}\t${reason ?: ""}"
            rows += row
            if (status == "UNSPAWNED") hitLines += row
        }
        val stale = allowed.keys.filter { n -> names.npcs[n]?.let { it in showable || it !in bound } ?: true }
        val summary =
            "WORLD-BOUND-NPCS unspawned=$hits allowlisted=$listed bulk=$bulk bound=${bound.size} " +
                "scripts=${classes.size} failed_scripts=${failedScripts.size} stale_allowlist=${stale.size}"
        writeReport(summary, rows, failedScripts, stale)
        println(summary + "\n" + hitLines.joinToString("\n"))
        check(hits == 0) {
            "$summary: op-bound npcs with no world [[spawn]] (spawn at the Wiki tile in world-spawns, " +
                "or allowlist with a reason in $ALLOWLIST)\n" + hitLines.joinToString("\n")
        }
    }

    private fun isBulk(owner: String, typesPerOwner: Map<String, Set<Int>>): Boolean {
        val pkg = owner.substringBeforeLast('.')
        return pkg.startsWith("org.rsmod.content.generic") || pkg.startsWith("org.rsmod.api") ||
            (typesPerOwner[owner]?.size ?: 0) > BULK
    }

    /** Owner session for the report: quest, skilling, ui or world. */
    private fun bucket(owner: String): String =
        when {
            owner.startsWith("org.rsmod.content.quests") -> "quest:" + owner.removePrefix("org.rsmod.content.quests.").substringBefore('.')
            owner.startsWith("org.rsmod.content.skills") -> "skilling"
            owner.startsWith("org.rsmod.content.interfaces") -> "ui"
            else -> "world"
        }

    private fun writeReport(summary: String, rows: List<String>, failed: List<String>, stale: List<String>) {
        val out = File(repoRoot, ".data/integ/world-bound-npcs.tsv")
        out.parentFile.mkdirs()
        out.writeText(
            buildString {
                append("# $summary\n")
                append("status\towner\tnpc\tid\tname\tevents\tscripts\treason\n")
                rows.forEach { append(it).append('\n') }
                failed.forEach { append("failed_script\t").append(it).append('\n') }
                stale.forEach { append("stale_allowlist\t").append(it).append('\n') }
            }
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun pluginScripts(): List<Class<out PluginScript>> =
        ClassGraph().enableClassInfo().acceptPackages("org.rsmod").scan().use { result ->
            result
                .getSubclasses(PluginScript::class.java.name)
                .filter { !it.isAbstract && !it.isInterface }
                .mapNotNull { runCatching { it.loadClass() }.getOrNull() }
                .filter { !Modifier.isAbstract(it.modifiers) && PluginScript::class.java.isAssignableFrom(it) }
                .map { it as Class<out PluginScript> }
                .sortedBy { it.name }
        }

    private fun firstLine(t: Throwable): String = (t.message ?: "").lineSequence().firstOrNull().orEmpty().take(160)

    private val repoRoot: File by lazy {
        generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "content/areas").isDirectory }
            ?: error("No content/areas above ${System.getProperty("user.dir")}")
    }

    /** Npc names of every content toml `[[spawn]]` with coords (what the map packer spawns). */
    private fun readSpawns(): List<String> {
        val out = ArrayList<String>()
        File(repoRoot, "content")
            .walkTopDown()
            .filter { it.isFile && it.extension == "toml" && "/build/" !in it.invariantSeparatorsPath }
            .forEach { file ->
                var npc: String? = null
                for (line in file.readLines()) {
                    if (line.startsWith("[[")) npc = null
                    NPC.find(line)?.let { npc = it.groupValues[1] }
                    if (!COORDS.containsMatchIn(line)) continue
                    out += npc ?: continue
                }
            }
        return out
    }

    private fun readAllowlist(): Map<String, String> =
        File(repoRoot, ALLOWLIST).takeIf { it.isFile }?.readLines().orEmpty()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.split('\t') }
            .associate { it[0].trim() to it.getOrElse(1) { "" }.trim() }

    private fun readList(path: String): Set<String> =
        File(repoRoot, path).takeIf { it.isFile }?.readLines().orEmpty()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .toSet()

    private companion object {
        const val BULK = 40
        const val ALLOWLIST = "content/areas/misc/world-spawns/src/integration/resources/world-bound-npc-allowlist.tsv"
        const val RUNTIME_SPAWNED = "tools/wiki-spawns/runtime_spawned_npcs.txt"
        val NPC = Regex("""^npc\s*=\s*'([^']+)'""")
        val COORDS = Regex("""^coords\s*=\s*'[^']+'""")

        val TYPE_KEYED: List<Pair<String, Class<*>>> =
            listOf(
                "Op1" to NpcEvents.Op1::class.java,
                "Op2" to NpcEvents.Op2::class.java,
                "Op3" to NpcEvents.Op3::class.java,
                "Op4" to NpcEvents.Op4::class.java,
                "Op5" to NpcEvents.Op5::class.java,
                "Ap1" to NpcEvents.Ap1::class.java,
                "Ap2" to NpcEvents.Ap2::class.java,
                "Ap3" to NpcEvents.Ap3::class.java,
                "Ap4" to NpcEvents.Ap4::class.java,
                "Ap5" to NpcEvents.Ap5::class.java,
                "OpU" to NpcUDefaultEvents.OpType::class.java,
                "ApU" to NpcUDefaultEvents.ApType::class.java,
            )

        /** Keys composed as (npc type, obj/component): the npc type is the high int. */
        val HIGH_KEYED: List<Pair<String, Class<*>>> =
            listOf(
                "OpU" to NpcUEvents.Op::class.java,
                "ApU" to NpcUEvents.Ap::class.java,
                "OpT" to NpcTEvents.Op::class.java,
                "ApT" to NpcTEvents.Ap::class.java,
            )
    }
}
