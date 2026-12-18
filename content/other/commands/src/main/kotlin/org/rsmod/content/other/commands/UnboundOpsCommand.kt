package org.rsmod.content.other.commands

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import org.rsmod.api.player.events.interact.LocContentEvents
import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.api.player.events.interact.LocDefaultEvents
import org.rsmod.api.player.events.interact.LocEvents
import org.rsmod.api.player.events.interact.LocUnimplementedEvents
import org.rsmod.api.player.events.interact.NpcContentEvents
import org.rsmod.api.player.events.interact.NpcDefaultEvents
import org.rsmod.api.player.events.interact.NpcEvents
import org.rsmod.api.player.events.interact.NpcUnimplementedEvents
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.ui.IfModalButton
import org.rsmod.api.player.ui.IfOverlayButton
import org.rsmod.events.EventBus
import org.rsmod.events.SuspendEvent
import org.rsmod.game.cheat.Cheat
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.loc.LocEntity
import org.rsmod.game.loc.LocZoneKey
import org.rsmod.game.map.LocZoneStorage
import org.rsmod.game.type.comp.ComponentTypeList
import org.rsmod.game.type.comp.UnpackedComponentType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

private val logger = InlineLogger()

/**
 * `::unboundops` (manager's audit request): every op1-op5 with a label on a spawned npc or a map /
 * spawned loc that no script handles (the "Nothing interesting happens." ops), written to
 * `.data/logs/unbound-ops.tsv`, most common first.
 *
 * "Handled" is asked of the live [EventBus] the same way the interaction code asks it: a type
 * script, a content-group script, or a default script for that op (op or ap). A multiloc /
 * multinpc's children are checked as their own rows (any child can be the one a player sees).
 * An op no script binds but an [OpInterceptors] interceptor may claim (door / ladder fallbacks,
 * clue steps, ...: their `auditCovers`) or that `unbound-ops-notes.tsv` (this module's resources)
 * explains goes to `.data/logs/unbound-ops-covered.tsv` with who covers it, not the unbound list.
 * Notes are how world/skilling mark false positives: `kind  id-or-name  op  note`, op `*` = all,
 * or `region  x1,z1,x2,z2  *  note` for every op in a box (POH templates, instance copies).
 * A multiloc / multinpc child also counts as handled when its base is (the interaction code falls
 * back to the base type's script), and `*UnimplementedEvents` scripts count as handled.
 *
 * It also writes `.data/logs/unbound-ifbuttons.tsv`: every `UNHANDLED` button the server logged in
 * `.data/logs/gameplay*.log` (real clicks, with counts), then the components of the interfaces
 * open for the player running it (or, from a trigger file, for every online player) that have op
 * labels but no button script. The second part can
 * include buttons the client handles itself (`client_onop` = 1 means the component has a cs2 op
 * listener), so the clicked list is the stronger signal.
 */
class UnboundOpsCommand
@Inject
constructor(
    private val eventBus: EventBus,
    private val locTypes: LocTypeList,
    private val npcTypes: NpcTypeList,
    private val locZones: LocZoneStorage,
    private val npcList: NpcList,
    private val componentTypes: ComponentTypeList,
    private val playerList: PlayerList,
    private val protectedAccess: ProtectedAccessLauncher,
) : PluginScript() {
    private val componentsByInterface: Map<Int, List<UnpackedComponentType>> by lazy {
        componentTypes.values.groupBy { it.interfaceId }
    }

    override fun ScriptContext.startup() {
        onCommand("unboundops", "Dump unhandled npc/loc ops to .data/logs/unbound-ops.tsv", ::dump)
    }

    private class Row(val kind: String, val id: Int, val name: String, val op: Int, val label: String) {
        var count = 0
        var sample = ""
        var coveredBy = ""
    }

    /** `kind<TAB>id-or-name<TAB>op` (op `opN` or `*`) -> note, from the notes resource. */
    private val notes: Map<String, String> by lazy { loadNotes() }

    private class Region(val x1: Int, val z1: Int, val x2: Int, val z2: Int, val note: String) {
        fun contains(c: CoordGrid): Boolean = c.x in x1..x2 && c.z in z1..z2
    }

    private val regions: List<Region> by lazy {
        notes.entries.mapNotNull { (key, note) ->
            val cols = key.split('\t')
            if (cols[0] != "region") return@mapNotNull null
            val n = cols[1].split(',').mapNotNull { it.trim().toIntOrNull() }
            if (n.size != 4) return@mapNotNull null
            Region(minOf(n[0], n[2]), minOf(n[1], n[3]), maxOf(n[0], n[2]), maxOf(n[1], n[3]), note)
        }
    }

    private fun regionNote(coords: CoordGrid): String? = regions.firstOrNull { it.contains(coords) }?.note

    private fun loadNotes(): Map<String, String> {
        val stream = javaClass.getResourceAsStream("unbound-ops-notes.tsv") ?: return emptyMap()
        val out = HashMap<String, String>()
        stream.bufferedReader().useLines { lines ->
            for (line in lines) {
                if (line.isBlank() || line.startsWith("#")) continue
                val cols = line.split('\t')
                if (cols.size < 4) continue
                val key = "${cols[0].trim().lowercase()}\t${cols[1].trim().lowercase()}"
                out["$key\t${cols[2].trim().lowercase()}"] = cols[3].trim()
            }
        }
        return out
    }

    private fun note(kind: String, id: Int, name: String, op: Int): String? {
        for (key in listOf(id.toString(), name.lowercase())) {
            notes["$kind\t$key\top$op"]?.let { return it }
            notes["$kind\t$key\t*"]?.let { return it }
        }
        return null
    }

    /**
     * The game-thread part: loc / npc / open-interface lists only (cheap). Everything else runs on
     * [worker] (Ryan was disconnected when the whole scan ran on the game thread, 2026-11-28).
     */
    private class Snapshot(
        /** Pairs of (packed LocEntity, packed CoordGrid). */
        val locs: IntArray,
        /** Pairs of (npc type id, packed spawn CoordGrid). */
        val npcs: IntArray,
        /** (interface id, isOverlay) open for the player(s). */
        val open: List<Pair<Int, Boolean>>,
    )

    private fun snapshot(player: Player?): Snapshot {
        var locs = IntArray(1 shl 20)
        var size = 0
        for (map in listOf(locZones.mapLocs, locZones.spawnedLocs)) {
            map.forEachZone { zone, zoneLocs ->
                val iter = zoneLocs.byte2IntEntrySet().iterator()
                while (iter.hasNext()) {
                    val entry = iter.next()
                    val key = LocZoneKey(entry.byteKey)
                    val coords =
                        CoordGrid(zone.x * ZONE_SIZE + key.x, zone.z * ZONE_SIZE + key.z, zone.level)
                    if (size + 2 > locs.size) locs = locs.copyOf(locs.size * 2)
                    locs[size++] = entry.intValue
                    locs[size++] = coords.packed
                }
            }
        }
        val npcs = IntArray(npcList.count() * 2)
        var n = 0
        for (npc in npcList) {
            if (n + 2 > npcs.size) break
            npcs[n++] = npc.type.id
            // Spawn coords, not current ones: a wandering npc never moves its row to another map
            // square between dumps (C1 keys rows on the square).
            npcs[n++] = npc.spawnCoords.packed
        }
        val players = if (player != null) listOf(player) else playerList.toList()
        val open =
            players
                .flatMap { p ->
                    p.ui.overlays.values.map { it to true } + p.ui.modals.values.map { it to false }
                }
                .distinct()
        return Snapshot(locs.copyOf(size), npcs.copyOf(n), open)
    }

    /**
     * Snapshots on the calling (game) thread, then scans and writes the TSVs on [worker]. The
     * future completes with the summary line (or the failure).
     */
    fun dumpAsync(player: Player? = null): CompletableFuture<String> {
        val snapshot = snapshot(player)
        return CompletableFuture.supplyAsync({ scan(snapshot) }, worker)
            .exceptionally { e ->
                logger.error(e) { "unboundops failed" }
                "unboundops failed: $e"
            }
    }

    private fun dump(cheat: Cheat) {
        val player = cheat.player
        val result = dumpAsync(player)
        player.mes("unboundops: scanning in the background; you'll get a message when it's done.")
        val launched =
            protectedAccess.launch(player) {
                while (!result.isDone) delay(1)
                mes(result.get())
            }
        if (!launched) result.thenAccept { logger.info { it } }
    }

    /** Synchronous version (blocks the caller for the whole scan): prefer [dumpAsync]. */
    fun dumpAll(player: Player? = null): String = scan(snapshot(player))

    /** Writes both TSVs and returns the summary line. Runs off the game thread. */
    private fun scan(snapshot: Snapshot): String {
        val rows = LinkedHashMap<Long, Row>()
        val covered = LinkedHashMap<Long, Row>()
        fun add(kind: String, id: Int, name: String, op: Int, label: String, coords: String, by: String?) {
            val key = (if (kind == "npc") 1L shl 40 else 0L) or (id.toLong() shl 3) or op.toLong()
            val cover = by ?: note(kind, id, name, op)?.let { "note: $it" }
            // An op is covered only if every instance of it is: a later uncovered instance moves
            // it to the unbound list (removed from `covered` below, before writing).
            val into = if (cover != null) covered else rows
            val row = into.getOrPut(key) { Row(kind, id, name, op, label) }
            if (row.count++ == 0) row.sample = coords
            if (cover != null && row.coveredBy.isEmpty()) row.coveredBy = cover
        }

        // C1 op coverage (v8): built-area squares and unbound instances per square.
        val squaresA = HashSet<Int>()
        val squaresB = HashSet<Int>()
        val c1 = LinkedHashMap<String, C1Row>()

        var locs = 0
        var i = 0
        while (i < snapshot.locs.size) {
            val entity = LocEntity(snapshot.locs[i])
            val coords = CoordGrid(snapshot.locs[i + 1])
            i += 2
            run {
                locs++
                val base = locTypes.getOrDefault(entity.id, null) ?: return@run
                val sample = "${coords.x},${coords.z},${coords.level}"
                val square = square(coords)
                val region = regionNote(coords)?.let { "note: $it" }
                for (type in locVariants(base)) {
                    for (op in 1..OPS) {
                        val label = type.op.getOrNull(op - 1) ?: continue
                        if (label.isBlank() || label.equals("hidden", ignoreCase = true)) continue
                        if (locTypeBound(type, op) || (type !== base && locTypeBound(base, op))) {
                            squaresA += square
                        } else if (locContentBound(type, op) || (type !== base && locContentBound(base, op))) {
                            squaresB += square
                        }
                        if (locHandled(type, op) || (type !== base && locHandled(base, op))) continue
                        val icpt = OpInterceptors.auditLoc(type, entity.shape, coords, op, base)
                        if (icpt == null) {
                            val why = region ?: note("loc", type.id, type.name, op)?.let { "note: $it" }
                            c1Add(c1, "loc", base.id, type.id, type.name, op, label, square, sample, why)
                        }
                        add("loc", type.id, type.name, op, label, sample, region ?: icpt)
                    }
                }
            }
        }

        var npcs = 0
        var j = 0
        while (j < snapshot.npcs.size) {
            val npcType = npcTypes.getOrDefault(snapshot.npcs[j], null)
            val npcCoords = CoordGrid(snapshot.npcs[j + 1])
            j += 2
            npcType ?: continue
            npcs++
            val coords = npcCoords.let { "${it.x},${it.z},${it.level}" }
            val square = square(npcCoords)
            val region = regionNote(npcCoords)?.let { "note: $it" }
            for (type in npcVariants(npcType)) {
                for (op in 1..OPS) {
                    val label = type.op.getOrNull(op - 1) ?: continue
                    if (label.isBlank() || label.equals("hidden", ignoreCase = true)) continue
                    if (npcTypeBound(type, op) || (type !== npcType && npcTypeBound(npcType, op))) {
                        squaresA += square
                    } else if (npcContentBound(type, op) || (type !== npcType && npcContentBound(npcType, op))) {
                        squaresB += square
                    }
                    val handled =
                        npcHandled(type, op, label) || (type !== npcType && npcHandled(npcType, op, label))
                    if (handled) continue
                    val icpt = OpInterceptors.auditNpc(type, npcCoords, op)
                    if (icpt == null) {
                        val why = region ?: note("npc", type.id, type.name, op)?.let { "note: $it" }
                        c1Add(c1, "npc", npcType.id, type.id, type.name, op, label, square, coords, why)
                    }
                    add("npc", type.id, type.name, op, label, coords, region ?: icpt)
                }
            }
        }

        covered.keys.removeAll(rows.keys)
        val c1Summary = writeC1(c1, squaresA, squaresB)

        val labelCounts = rows.values.groupingBy { it.label.lowercase() }.eachCount()
        val sorted =
            rows.values.sortedWith(
                compareByDescending<Row> { it.count }
                    .thenByDescending { labelCounts[it.label.lowercase()] ?: 0 }
                    .thenBy { it.kind }
                    .thenBy { it.id }
            )
        val out = Path.of(".data", "logs", "unbound-ops.tsv")
        Files.createDirectories(out.parent)
        Files.newBufferedWriter(out).use { w ->
            w.write("type\tid\tname\top\tlabel\tspawn_count\tlabel_rows\tsample_coord\n")
            for (r in sorted) {
                val labelRows = labelCounts[r.label.lowercase()] ?: 0
                w.write("${r.kind}\t${r.id}\t${r.name}\top${r.op}\t${r.label}\t${r.count}\t$labelRows\t${r.sample}\n")
            }
        }
        val coveredOut = out.resolveSibling("unbound-ops-covered.tsv")
        Files.newBufferedWriter(coveredOut).use { w ->
            w.write("type\tid\tname\top\tlabel\tspawn_count\tcovered_by\tsample_coord\n")
            val byCover = covered.values.sortedWith(compareBy<Row> { it.coveredBy }.thenByDescending { it.count })
            for (r in byCover) {
                w.write("${r.kind}\t${r.id}\t${r.name}\top${r.op}\t${r.label}\t${r.count}\t${r.coveredBy}\t${r.sample}\n")
            }
        }
        val summary =
            "unboundops: ${sorted.size} unhandled ops (${sorted.count { it.kind == "loc" }} loc, " +
                "${sorted.count { it.kind == "npc" }} npc) across $locs locs and $npcs npcs -> $out " +
                "(${covered.size} covered by fallbacks/claims/notes -> $coveredOut)"
        val buttons = dumpButtons(snapshot.open)
        val all = "$summary; $c1Summary; $buttons interface button rows -> .data/logs/unbound-ifbuttons.tsv"
        logger.info { all }
        return all
    }

    private fun dumpButtons(open: List<Pair<Int, Boolean>>): Int {
        val clicked = HashMap<String, Int>()
        val lastSeen = HashMap<String, String>()
        val logs = Path.of(".data", "logs")
        if (Files.isDirectory(logs)) {
            Files.list(logs).use { files ->
                files
                    .filter { it.fileName.toString().matches(GAMEPLAY_LOG) }
                    .sorted()
                    .forEach { file ->
                        Files.readAllLines(file).forEach { line ->
                            val m = UNHANDLED.find(line) ?: return@forEach
                            val key = "${m.groupValues[2]}\t${m.groupValues[3]}\top${m.groupValues[4]}"
                            clicked[key] = (clicked[key] ?: 0) + 1
                            lastSeen[key] = m.groupValues[1]
                        }
                    }
            }
        }
        var rows = 0
        val out = logs.resolve("unbound-ifbuttons.tsv")
        Files.createDirectories(logs)
        Files.newBufferedWriter(out).use { w ->
            w.write("source\tkind\tcomponent\top\tlabel\tcount\tlast_seen\tclient_onop\n")
            for ((key, count) in clicked.entries.sortedByDescending { it.value }) {
                w.write("clicked\t$key\t\t$count\t${lastSeen[key]}\t\n")
                rows++
            }
            for ((interfaceId, overlay) in open) {
                for (comp in componentsByInterface[interfaceId].orEmpty()) {
                    val handled =
                        if (overlay) eventBus.keyed[IfOverlayButton::class.java, comp.packed] != null
                        else eventBus.isClaimed(IfModalButton::class.java, comp.packed)
                    if (handled) continue
                    for ((i, label) in comp.op.withIndex()) {
                        if (label.isBlank()) continue
                        val name = comp.internalName ?: "${comp.interfaceId}:${comp.packed and 0xFFFF}"
                        val kind = if (overlay) "overlay-button" else "modal-button"
                        val onop = if (comp.onOp != null) 1 else 0
                        w.write("open\t$kind\t$name\top${i + 1}\t$label\t\t\t$onop\n")
                        rows++
                    }
                }
            }
        }
        return rows
    }

    private fun locVariants(type: UnpackedLocType): List<UnpackedLocType> {
        if (type.multiLoc.isEmpty() && type.multiLocDefault <= 0) return listOf(type)
        val ids = type.multiLoc.map { it.toInt() and 0xFFFF } + type.multiLocDefault
        return listOf(type) + ids.distinct().mapNotNull { locTypes.getOrDefault(it, null) }
    }

    private fun npcVariants(type: UnpackedNpcType): List<UnpackedNpcType> {
        if (type.multiNpc.isEmpty() && type.multiNpcDefault <= 0) return listOf(type)
        val ids = type.multiNpc.map { it.toInt() and 0xFFFF } + type.multiNpcDefault
        return listOf(type) + ids.distinct().mapNotNull { npcTypes.getOrDefault(it, null) }
    }

    private fun has(type: Class<out SuspendEvent<*>>, key: Int): Boolean =
        @Suppress("UNCHECKED_CAST") eventBus.isClaimed(type as Class<SuspendEvent<*>>, key)

    private fun locHandled(type: UnpackedLocType, op: Int): Boolean {
        val i = op - 1
        return has(LOC_OP[i], type.id) ||
            has(LOC_AP[i], type.id) ||
            has(LOC_CONTENT_OP[i], type.contentGroup) ||
            has(LOC_CONTENT_AP[i], type.contentGroup) ||
            has(LOC_UNIMPLEMENTED[i], type.id) ||
            has(LOC_DEFAULT_OP[i], DEFAULT_KEY) ||
            has(LOC_DEFAULT_AP[i], DEFAULT_KEY)
    }

    /**
     * The npc default scripts are PvN combat's op2/ap2 (any npc's op2 starts a fight): they count
     * as handling an op only when its label is "Attack", so a "Talk-to" on op2 with no script of
     * its own is listed (it would start combat instead).
     */
    private fun npcHandled(type: UnpackedNpcType, op: Int, label: String): Boolean {
        val i = op - 1
        val attack = label.equals("Attack", ignoreCase = true)
        return npcTypeBound(type, op) ||
            npcContentBound(type, op) ||
            (attack && (has(NPC_DEFAULT_OP[i], DEFAULT_KEY) || has(NPC_DEFAULT_AP[i], DEFAULT_KEY)))
    }

    private fun locTypeBound(type: UnpackedLocType, op: Int): Boolean =
        has(LOC_OP[op - 1], type.id) || has(LOC_AP[op - 1], type.id) || has(LOC_UNIMPLEMENTED[op - 1], type.id)

    private fun locContentBound(type: UnpackedLocType, op: Int): Boolean =
        has(LOC_CONTENT_OP[op - 1], type.contentGroup) || has(LOC_CONTENT_AP[op - 1], type.contentGroup)

    private fun npcTypeBound(type: UnpackedNpcType, op: Int): Boolean =
        has(NPC_OP[op - 1], type.id) || has(NPC_AP[op - 1], type.id) || has(NPC_UNIMPLEMENTED[op - 1], type.id)

    private fun npcContentBound(type: UnpackedNpcType, op: Int): Boolean =
        has(NPC_CONTENT_OP[op - 1], type.contentGroup) || has(NPC_CONTENT_AP[op - 1], type.contentGroup)

    /** Map square id, as the cache groups maps: (mx shl 8) or mz, 64x64 tiles. */
    private fun square(c: CoordGrid): Int = ((c.x shr 6) shl 8) or (c.z shr 6)

    private class C1Row(
        val kind: String,
        val base: Int,
        val id: Int,
        val name: String,
        val op: Int,
        val label: String,
    ) {
        val squares = HashMap<Int, Int>()
        var sample = ""
        var note = ""
    }

    private fun c1Add(
        c1: MutableMap<String, C1Row>,
        kind: String,
        base: Int,
        id: Int,
        name: String,
        op: Int,
        label: String,
        square: Int,
        sample: String,
        note: String?,
    ) {
        val key = "$kind:$base:$id:$op"
        val row = c1.getOrPut(key) { C1Row(kind, base, id, name, op, label) }
        if (row.squares.isEmpty()) row.sample = sample
        row.squares.merge(square, 1, Int::plus)
        if (note != null && row.note.isEmpty()) row.note = note
    }

    /**
     * `unbound-ops-c1.tsv` for tools/quest-check/op_coverage.py (C1): every loc / npc op no script
     * or interceptor handles, one row per (spawned base type, shown type, op, map square; `base` is the
     * placed loc / npc, `id` the multi child the client shows, or the base), and `unbound-ops-squares.tsv`:
     * built-area squares, A = a placed loc / npc with a type-level script, B = content-group only.
     * Notes and region notes are not coverage here (C1's allow list owns that); they ride along.
     */
    private fun writeC1(c1: Map<String, C1Row>, squaresA: Set<Int>, squaresB: Set<Int>): String {
        val out = Path.of(".data", "logs", "unbound-ops-c1.tsv")
        Files.createDirectories(out.parent)
        Files.newBufferedWriter(out).use { w ->
            w.write("type\tid\tname\top\tlabel\tsquare\tcount\tsample_coord\tnote\tbase\n")
            for (r in c1.values) {
                for ((sq, n) in r.squares.toSortedMap()) {
                    w.write(
                        "${r.kind}\t${r.id}\t${r.name}\top${r.op}\t${r.label}\t$sq\t$n\t${r.sample}\t${r.note}\t${r.base}\n"
                    )
                }
            }
        }
        val sqOut = out.resolveSibling("unbound-ops-squares.tsv")
        Files.newBufferedWriter(sqOut).use { w ->
            w.write("square\tarea\n")
            for (sq in squaresA.sorted()) w.write("$sq\tA\n")
            for (sq in (squaresB - squaresA).sorted()) w.write("$sq\tB\n")
        }
        return "c1: ${c1.size} unbound type ops, built squares A ${squaresA.size} / B ${(squaresA + squaresB).size} -> $out"
    }

    private companion object {
        /** One background thread for audits (daemon: never holds up shutdown). */
        private val worker =
            Executors.newSingleThreadExecutor { r -> Thread(r, "unboundops").apply { isDaemon = true } }

        const val OPS = 5
        const val ZONE_SIZE = 8
        const val DEFAULT_KEY = -1

        /** gameplay.log and its dated rolls (not gameplay-problems, which repeats lines). */
        val GAMEPLAY_LOG = Regex("""gameplay(\.[0-9-]+\.[0-9]+)?\.log""")
        /** `<time> UNHANDLED player=<p> <kind>=<component> sub=<n> op=<n>` (GameplayLog). */
        val UNHANDLED =
            Regex(
                """^(\S+ \S+) UNHANDLED player=\S+ ((?:overlay|modal)-button)=(\S+) sub=\S+ op=(\d+)"""
            )

        val LOC_OP =
            listOf(
                LocEvents.Op1::class.java,
                LocEvents.Op2::class.java,
                LocEvents.Op3::class.java,
                LocEvents.Op4::class.java,
                LocEvents.Op5::class.java,
            )
        val LOC_AP =
            listOf(
                LocEvents.Ap1::class.java,
                LocEvents.Ap2::class.java,
                LocEvents.Ap3::class.java,
                LocEvents.Ap4::class.java,
                LocEvents.Ap5::class.java,
            )
        val LOC_CONTENT_OP =
            listOf(
                LocContentEvents.Op1::class.java,
                LocContentEvents.Op2::class.java,
                LocContentEvents.Op3::class.java,
                LocContentEvents.Op4::class.java,
                LocContentEvents.Op5::class.java,
            )
        val LOC_CONTENT_AP =
            listOf(
                LocContentEvents.Ap1::class.java,
                LocContentEvents.Ap2::class.java,
                LocContentEvents.Ap3::class.java,
                LocContentEvents.Ap4::class.java,
                LocContentEvents.Ap5::class.java,
            )
        val LOC_UNIMPLEMENTED =
            listOf(
                LocUnimplementedEvents.Op1::class.java,
                LocUnimplementedEvents.Op2::class.java,
                LocUnimplementedEvents.Op3::class.java,
                LocUnimplementedEvents.Op4::class.java,
                LocUnimplementedEvents.Op5::class.java,
            )
        val NPC_UNIMPLEMENTED =
            listOf(
                NpcUnimplementedEvents.Op1::class.java,
                NpcUnimplementedEvents.Op2::class.java,
                NpcUnimplementedEvents.Op3::class.java,
                NpcUnimplementedEvents.Op4::class.java,
                NpcUnimplementedEvents.Op5::class.java,
            )
        val LOC_DEFAULT_OP =
            listOf(
                LocDefaultEvents.Op1::class.java,
                LocDefaultEvents.Op2::class.java,
                LocDefaultEvents.Op3::class.java,
                LocDefaultEvents.Op4::class.java,
                LocDefaultEvents.Op5::class.java,
            )
        val LOC_DEFAULT_AP =
            listOf(
                LocDefaultEvents.Ap1::class.java,
                LocDefaultEvents.Ap2::class.java,
                LocDefaultEvents.Ap3::class.java,
                LocDefaultEvents.Ap4::class.java,
                LocDefaultEvents.Ap5::class.java,
            )
        val NPC_OP =
            listOf(
                NpcEvents.Op1::class.java,
                NpcEvents.Op2::class.java,
                NpcEvents.Op3::class.java,
                NpcEvents.Op4::class.java,
                NpcEvents.Op5::class.java,
            )
        val NPC_AP =
            listOf(
                NpcEvents.Ap1::class.java,
                NpcEvents.Ap2::class.java,
                NpcEvents.Ap3::class.java,
                NpcEvents.Ap4::class.java,
                NpcEvents.Ap5::class.java,
            )
        val NPC_CONTENT_OP =
            listOf(
                NpcContentEvents.Op1::class.java,
                NpcContentEvents.Op2::class.java,
                NpcContentEvents.Op3::class.java,
                NpcContentEvents.Op4::class.java,
                NpcContentEvents.Op5::class.java,
            )
        val NPC_CONTENT_AP =
            listOf(
                NpcContentEvents.Ap1::class.java,
                NpcContentEvents.Ap2::class.java,
                NpcContentEvents.Ap3::class.java,
                NpcContentEvents.Ap4::class.java,
                NpcContentEvents.Ap5::class.java,
            )
        val NPC_DEFAULT_OP =
            listOf(
                NpcDefaultEvents.Op1::class.java,
                NpcDefaultEvents.Op2::class.java,
                NpcDefaultEvents.Op3::class.java,
                NpcDefaultEvents.Op4::class.java,
                NpcDefaultEvents.Op5::class.java,
            )
        val NPC_DEFAULT_AP =
            listOf(
                NpcDefaultEvents.Ap1::class.java,
                NpcDefaultEvents.Ap2::class.java,
                NpcDefaultEvents.Ap3::class.java,
                NpcDefaultEvents.Ap4::class.java,
                NpcDefaultEvents.Ap5::class.java,
            )
    }
}
