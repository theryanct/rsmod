package org.rsmod.content.quests.questcheck

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.script.onEvent
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

private val logger = InlineLogger()

/**
 * QUEST CHECK, boot half (manager's quest-quality program). Runs only when the JVM has
 * `-Drsmod.questcheck=true` (CI's Batch boot job; live never sets it), once, on the first game
 * cycle after startup (npcs spawned, map loaded), on a background thread.
 *
 * Reads the static half's output (`tools/quest-check/quest_check.py` -> `.data/quest-check/`),
 * adds the boot checks, and writes `.data/logs/quest-check.tsv`:
 *   quest, owner, check, level, subject, detail, location
 * then logs `questcheck: E errors, W warns`. Report-only for now (CI doesn't fail on it).
 *
 * Boot checks:
 * - 6 transports: every teleport destination the static pass extracted is on a loaded mapsquare
 *   (ERROR if not) and on a walkable tile (WARN if blocked: some land next to a loc on purpose).
 * - 1-3 (npc spawns, loc handlers, reachability) read world's QuestAudit manifest once it lands.
 */
class QuestCheckScript @Inject constructor(private val collision: CollisionFlagMap) : PluginScript() {
    private var ran = false

    override fun ScriptContext.startup() {
        if (System.getProperty(PROPERTY) != "true") return
        onEvent<GameLifecycle.LateCycle> {
            if (ran) return@onEvent
            ran = true
            worker.execute {
                val summary = runCatching { run() }.getOrElse { e ->
                    logger.error(e) { "questcheck failed" }
                    "questcheck: failed ($e)"
                }
                logger.info { summary }
            }
        }
    }

    private class Finding(
        val quest: String,
        val owner: String,
        val check: String,
        val level: String,
        val subject: String,
        val detail: String,
        val location: String,
    )

    private fun run(): String {
        val findings = mutableListOf<Finding>()
        val static = Path.of(".data", "quest-check", "static.tsv")
        if (Files.exists(static)) {
            for (cols in readTsv(static)) {
                if (cols.size >= 7) findings += Finding(cols[0], cols[1], cols[2], cols[3], cols[4], cols[5], cols[6])
            }
        }
        val owners =
            readTsv(Path.of("tools", "quest-check", "quest_owners.tsv"))
                .filter { it.size >= 2 }
                .associate { it[0].lowercase() to it[1] }
        checkTeleports(findings, owners)

        val out = Path.of(".data", "logs", "quest-check.tsv")
        Files.createDirectories(out.parent)
        Files.newBufferedWriter(out).use { w ->
            w.write("quest\towner\tcheck\tlevel\tsubject\tdetail\tlocation\n")
            for (f in findings.sortedWith(compareBy({ it.level != "ERROR" }, { it.owner }, { it.quest }))) {
                w.write("${f.quest}\t${f.owner}\t${f.check}\t${f.level}\t${f.subject}\t${f.detail}\t${f.location}\n")
            }
        }
        val errors = findings.count { it.level == "ERROR" }
        val warns = findings.count { it.level == "WARN" }
        val byOwner =
            findings.groupBy { it.owner }.entries.joinToString { (owner, list) ->
                "$owner ${list.count { it.level == "ERROR" }}E/${list.count { it.level == "WARN" }}W"
            }
        return "questcheck: $errors errors, $warns warns ($byOwner) -> $out"
    }

    private fun checkTeleports(findings: MutableList<Finding>, owners: Map<String, String>) {
        val file = Path.of(".data", "quest-check", "teleports.tsv")
        if (!Files.exists(file)) {
            findings += Finding("-", "-", "6-transport", "WARN", "teleports.tsv", "static pass not run", "-")
            return
        }
        for (cols in readTsv(file)) {
            if (cols.size < 5) continue
            val (quest, xs, zs, ls, location) = cols
            val x = xs.toIntOrNull() ?: continue
            val z = zs.toIntOrNull() ?: continue
            val level = ls.toIntOrNull() ?: continue
            val owner = owners[quest.lowercase()] ?: "unassigned"
            val subject = "$x,$z,$level"
            if (!collision.isZoneAllocated(x, z, level)) {
                findings += Finding(quest, owner, "6-transport", "ERROR", subject, "destination mapsquare not loaded on that plane", location)
                continue
            }
            val flags = collision[x, z, level]
            if (flags and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK) != 0) {
                findings += Finding(quest, owner, "6-transport", "WARN", subject, "destination tile is blocked", location)
            }
        }
    }

    private fun readTsv(path: Path): List<List<String>> {
        if (!Files.exists(path)) return emptyList()
        return Files.readAllLines(path)
            .drop(1)
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.split('\t') }
    }

    private companion object {
        const val PROPERTY = "rsmod.questcheck"
        val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "questcheck").apply { isDaemon = true } }
    }
}
