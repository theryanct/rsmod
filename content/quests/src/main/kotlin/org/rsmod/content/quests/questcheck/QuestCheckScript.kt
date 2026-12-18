package org.rsmod.content.quests.questcheck

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.script.onEvent
import org.rsmod.content.quests.framework.QuestAudit
import org.rsmod.game.entity.NpcList
import org.rsmod.game.loc.LocEntity
import org.rsmod.game.loc.LocZoneKey
import org.rsmod.game.map.LocZoneStorage
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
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
 * - 1 npcs: every npc a quest binds (QuestAudit manifest) is spawned, or is a child of a spawned
 *   multinpc. An op bind on a child X that is only spawned via its base B, with no forwardBase
 *   B->X: INFO (was ERROR until world's engine fix keyed npc op events on the matched child). Bound but never present: ERROR for
 *   Talk-to / QuestTalk binds, WARN for others (may be a temporary quest spawn).
 * - 2 locs: every loc a quest binds is placed in the world (itself or as a multiloc child): WARN if
 *   not (it may be spawned by the quest).
 * - 3 reachability: every placed quest loc and spawned quest npc has a walkable tile next to it:
 *   WARN if not (ap-range ops like hopper controls can be fine).
 * World data (npcs, locs) is snapshotted on the game thread; the checks run on a worker.
 */
class QuestCheckScript
@Inject
constructor(
    private val collision: CollisionFlagMap,
    private val npcList: NpcList,
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val locZones: LocZoneStorage,
) : PluginScript() {
    private var ran = false

    override fun ScriptContext.startup() {
        if (System.getProperty(PROPERTY) != "true") return
        onEvent<GameLifecycle.LateCycle> {
            if (ran) return@onEvent
            ran = true
            val world = snapshot()
            worker.execute {
                val summary = runCatching { run(world) }.getOrElse { e ->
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

    /** Spawned npc (type id, coords) and placed loc (packed entity, coords) pairs. */
    private class World(val npcs: List<Pair<Int, CoordGrid>>, val locs: List<Pair<Int, CoordGrid>>)

    private fun snapshot(): World {
        val npcs = npcList.map { it.type.id to it.coords }
        val locs = ArrayList<Pair<Int, CoordGrid>>()
        for (map in listOf(locZones.mapLocs, locZones.spawnedLocs)) {
            map.forEachZone { zone, zoneLocs ->
                val iter = zoneLocs.byte2IntEntrySet().iterator()
                while (iter.hasNext()) {
                    val entry = iter.next()
                    val key = LocZoneKey(entry.byteKey)
                    val coords = CoordGrid(zone.x * 8 + key.x, zone.z * 8 + key.z, zone.level)
                    locs += entry.intValue to coords
                }
            }
        }
        return World(npcs, locs)
    }

    /**
     * 8 op-label: every onNpcOpLabel / onLocOpLabel / onNpcApLabel / onLocApLabel / onHeldOpLabel
     * that found no op with its label (QuestAudit.misses: nothing was bound there).
     * - ALLOWED (INFO): the same script bound that label on another type (a loop over a npc's or
     *   loc's forms, where only some forms carry it), or the miss is in oplabel_allow.tsv.
     * - otherwise ERROR: content that silently does nothing. Owner: the owning quest's
     *   (quest_owners.tsv; unlisted = world) for quest code, else by package. The detail names the
     *   multinpc / multiloc forms that DO carry the label (bind those instead).
     * Logged as `oplabel-miss:` lines plus `oplabel-miss: N unallowed, A allowed` (boot-test.sh
     * fails when N exceeds tools/quest-check/oplabel_max.txt: a ratchet down to 0).
     */
    private fun checkOpLabels(findings: MutableList<Finding>, owners: Map<String, String>) {
        val misses = QuestAudit.misses()
        val binds = QuestAudit.binds()
        val allow =
            readTsv(Path.of("tools", "quest-check", "oplabel_allow.tsv"))
                .filter { it.size >= 3 }
                .map { "${it[0].lowercase()}\t${it[1]}\t${it[2].lowercase()}" }
                .toSet()
        val questOwners =
            QuestAudit.manifest().map { it.definedIn to (owners[it.quest.name.lowercase()] ?: "world") }
        var unallowed = 0
        var allowed = 0
        for (miss in misses) {
            val kind = miss.kind.name.lowercase()
            val name = miss.name ?: miss.id.toString()
            val subject = "$kind $name"
            val carriers = carriers(miss)
            val hasOps = miss.ops.split('|').any { it != "-" }
            val bound = { id: Int ->
                binds.any { it.kind == miss.kind && it.id == id && it.use.endsWith(" ${miss.label}", ignoreCase = true) }
            }
            val sibling =
                binds.firstOrNull {
                    it.site == miss.site && it.kind == miss.kind && it.use.endsWith(" ${miss.label}", ignoreCase = true)
                }
            val listed = "$kind\t$name\t${miss.label.lowercase()}" in allow
            val owner =
                questOwners.firstOrNull { miss.site.startsWith(it.first + ".") }?.second ?: opLabelOwner(miss.site)
            val unbound = carriers.filter { !bound(it.first) }
            val why =
                when {
                    listed -> "oplabel_allow.tsv"
                    // A form carries the op: harmless only once every such form is bound itself.
                    carriers.isNotEmpty() ->
                        if (unbound.isEmpty()) "every form carrying it is bound (${carriers.joinToString { it.second }})" else null
                    // No form has the label: nothing to click, unless this type's own ops were the target.
                    !hasOps -> "no form has the op (not clickable)"
                    sibling != null -> "form loop: bound on ${sibling.name} (${sibling.use})"
                    else -> null
                }
            if (why != null) {
                allowed++
                logger.info { "oplabel-miss: ALLOWED $owner ${miss.site} $subject '${miss.label}' ($why)" }
                findings += Finding("-", owner, "8-oplabel", "INFO", subject, "no '${miss.label}' op; allowed: $why", miss.site)
                continue
            }
            unallowed++
            val detail =
                "no '${miss.label}' op (ops ${miss.ops}); " +
                    if (carriers.isEmpty()) "no form carries it (wrong type or label?)"
                    else "carried by unbound ${unbound.joinToString { it.second }}: bind those"
            logger.info { "oplabel-miss: ERROR $owner ${miss.site} $subject $detail" }
            findings += Finding("-", owner, "8-oplabel", "ERROR", subject, detail, miss.site)
        }
        logger.info { "oplabel-miss: $unallowed unallowed, $allowed allowed" }
    }

    /** The multinpc / multiloc forms of [miss]'s type whose op list has its label (id, name). */
    private fun carriers(miss: QuestAudit.Miss): List<Pair<Int, String>> {
        fun has(ops: Array<String?>) = ops.any { it.equals(miss.label, ignoreCase = true) }
        return when (miss.kind) {
            QuestAudit.Kind.Npc -> {
                val base = npcTypes[miss.id] ?: return emptyList()
                val ids = base.multiNpc.map { it.toInt() and 0xFFFF } + base.multiNpcDefault
                ids.filter { it > 0 && it != 0xFFFF }.distinct().mapNotNull { npcTypes[it] }
                    .filter { has(it.op) }.map { it.id to (it.internalName ?: it.id.toString()) }
            }
            QuestAudit.Kind.Loc -> {
                val base = locTypes[miss.id] ?: return emptyList()
                val ids = base.multiLoc.map { it.toInt() and 0xFFFF } + base.multiLocDefault
                ids.filter { it > 0 && it != 0xFFFF }.distinct().mapNotNull { locTypes[it] }
                    .filter { has(it.op) }.map { it.id to (it.internalName ?: it.id.toString()) }
            }
            QuestAudit.Kind.Obj -> emptyList()
        }
    }

    private fun opLabelOwner(site: String): String =
        when {
            site.startsWith("org.rsmod.content.skills.") -> "skilling"
            site.startsWith("org.rsmod.content.interfaces.") -> "ui"
            else -> "world"
        }

    private fun run(world: World): String {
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
        checkBinds(world, findings, owners)
        checkOpLabels(findings, owners)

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
            if (!walkable(x, z, level)) {
                val near = nearestWalkable(x, z, level)?.let { "nearest walkable ${it.first},${it.second},$level" }
                findings += Finding(quest, owner, "6-transport", "WARN", subject,
                    "destination tile is blocked" + (near?.let { "; $it" } ?: ""), location)
            }
        }
    }

    private fun checkBinds(world: World, findings: MutableList<Finding>, owners: Map<String, String>) {
        // Spawned npc types, and the multinpc children reachable from each spawned base.
        val spawned = world.npcs.groupBy({ it.first }, { it.second })
        val childOf = HashMap<Int, MutableSet<Int>>()
        for (base in spawned.keys) {
            val type = npcTypes[base] ?: continue
            for (child in type.multiNpc) childOf.getOrPut(child.toInt() and 0xFFFF) { mutableSetOf() } += base
            if (type.multiNpcDefault > 0) childOf.getOrPut(type.multiNpcDefault) { mutableSetOf() } += base
        }
        // Placed loc types (base and multiloc children) with their positions.
        val placed = HashMap<Int, MutableList<Pair<Int, CoordGrid>>>()
        for ((packed, coords) in world.locs) {
            val entity = LocEntity(packed)
            placed.getOrPut(entity.id) { mutableListOf() } += packed to coords
            val type = locTypes[entity.id] ?: continue
            for (child in type.multiLoc) {
                placed.getOrPut(child.toInt() and 0xFFFF) { mutableListOf() } += packed to coords
            }
            if (type.multiLocDefault > 0) placed.getOrPut(type.multiLocDefault) { mutableListOf() } += packed to coords
        }
        val allBinds = QuestAudit.binds()
        // Npcs the quest code spawns itself (static pass): bound-but-absent is expected for them.
        val questSpawned =
            Path.of(".data", "quest-check", "spawned_npcs.txt").let { f ->
                if (Files.exists(f)) Files.readAllLines(f).map { it.trim() }.filter { it.isNotEmpty() }.toSet()
                else emptySet()
            }
        val reported = HashSet<Pair<String, Int>>()
        for (manifest in QuestAudit.manifest()) {
            val quest = manifest.quest.name
            val owner = owners[quest.lowercase()] ?: "unassigned"
            fun add(check: String, level: String, subject: String, detail: String, site: String) {
                findings += Finding(quest, owner, check, level, subject, detail, site)
            }
            for (bind in manifest.binds.distinctBy { Triple(it.kind, it.id, it.use) }) {
                val subject = "${bind.kind.name.lowercase()} ${bind.name ?: bind.id} (${bind.use})"
                when (bind.kind) {
                    QuestAudit.Kind.Npc -> {
                        val talk = bind.use.contains("Talk", ignoreCase = true) || bind.use.startsWith("QuestTalk")
                        val here = spawned[bind.id]
                        if (here != null) {
                            checkReach(here, 1, 1, quest, owner, subject, bind.site, findings)
                            continue
                        }
                        val bases = childOf[bind.id]
                        if (bases != null) {
                            val forwarded =
                                allBinds.any { b ->
                                    b.kind == QuestAudit.Kind.Npc &&
                                        b.use.startsWith("QuestTalk.forwardBase") &&
                                        b.id in bases
                                }
                            // Op events key on the spawned base id, so a bind on the child never
                            // fires without a forwardBase (skilling: TBWT brothers, Watchtower
                            // shamans; world: Sedridor, Lathas).
                            if (!forwarded) {
                                // INFO since world's fix/multinpc-child-ops: npc op events key on
                                // the matched multinpc child (base as fallback), so these fire.
                                add("1-npc", "INFO", subject,
                                    "only spawned as multinpc base ${bases.joinToString()} and no forwardBase: clicks never reach it",
                                    bind.site)
                            }
                            continue
                        }
                        // One row per quest npc (its Talk-to and QuestTalk binds are the same npc).
                        if (!reported.add(quest to bind.id)) continue
                        val level =
                            when {
                                bind.name in questSpawned -> "INFO"
                                talk -> "ERROR"
                                else -> "WARN"
                            }
                        val why =
                            if (level == "INFO") "not a world spawn; the quest spawns it"
                            else "bound but never spawned (nor a multinpc child of a spawn)"
                        add("1-npc", level, subject, why, bind.site)
                    }
                    QuestAudit.Kind.Loc -> {
                        val instances = placed[bind.id]
                        if (instances == null) {
                            add("2-loc", "WARN", subject, "bound loc is not placed in the world (quest-spawned?)", bind.site)
                            continue
                        }
                        val type = locTypes[bind.id]
                        checkReach(instances.map { it.second }, type?.width ?: 1, type?.length ?: 1,
                            quest, owner, subject, bind.site, findings)
                    }
                    QuestAudit.Kind.Obj -> Unit
                }
            }
        }
    }

    /** WARN if none of [coords] (up to 8 checked) has a walkable tile around its footprint. */
    private fun checkReach(
        coords: List<CoordGrid>,
        width: Int,
        length: Int,
        quest: String,
        owner: String,
        subject: String,
        site: String,
        findings: MutableList<Finding>,
    ) {
        val sample = coords.take(8)
        val reachable =
            sample.any { c ->
                val size = maxOf(width, length)
                (c.x - 1..c.x + size).any { x ->
                    (c.z - 1..c.z + size).any { z ->
                        val edge = x == c.x - 1 || x == c.x + size || z == c.z - 1 || z == c.z + size
                        edge && collision.isZoneAllocated(x, z, c.level) &&
                            collision[x, z, c.level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK) == 0
                    }
                }
            }
        if (!reachable) {
            val at = sample.first().let { "${it.x},${it.z},${it.level}" }
            findings += Finding(quest, owner, "3-reach", "WARN", subject, "no walkable tile next to it (at $at)", site)
        }
    }

    private fun walkable(x: Int, z: Int, level: Int): Boolean =
        collision.isZoneAllocated(x, z, level) &&
            collision[x, z, level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK) == 0

    /** The closest walkable tile within 5 (Chebyshev rings), for the fix hint. */
    private fun nearestWalkable(x: Int, z: Int, level: Int): Pair<Int, Int>? {
        for (r in 1..5) {
            for (dx in -r..r) {
                for (dz in -r..r) {
                    if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dz)) != r) continue
                    if (walkable(x + dx, z + dz, level)) return (x + dx) to (z + dz)
                }
            }
        }
        return null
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
