package org.rsmod.content.quests.playthrough

import com.google.inject.Guice
import java.io.File
import kotlin.math.abs
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.player.events.interact.NpcContentEvents
import org.rsmod.api.player.events.interact.NpcDefaultEvents
import org.rsmod.api.player.events.interact.NpcEvents
import org.rsmod.api.player.events.interact.NpcUnimplementedEvents
import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.type.symbols.name.NameMapping
import org.rsmod.content.quests.framework.NpcBarriers
import org.rsmod.events.EventBus
import org.rsmod.game.entity.npc.NpcBarrierRules
import org.rsmod.game.loc.LocEntity
import org.rsmod.game.loc.LocZoneKey
import org.rsmod.game.map.LocZoneStorage
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.LineValidator
import org.rsmod.routefinder.StepValidator
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag
import org.rsmod.routefinder.util.Rotations
import org.rsmod.server.shared.module.SymbolModule

/**
 * Regression (Tree Gnome Village, 2026-11-29: Tracker gnome 2 sits in a jail cell behind railing
 * that is blockwalk but not blockrange, so Talk-to said "I can't reach that!" while OSRS talks to
 * him through the bars; fixed with an ap trigger + isWithinApRange). The npc twin of
 * QuestLocReachSweepTest.
 *
 * Every world npc spawn (`[[spawn]]` npc/coords in the `.toml` files under
 * `content/<module>/src/main/resources`, the files MapNpcSpawnBuilder packs) whose type, or a
 * multinpc variant of it, has an op bound by a quest or generic shop script (EventBus owner under
 * `org.rsmod.content.quests` / `org.rsmod.content.generic.shops`), or is flagged in
 * `npc_barriers.tsv`, is checked for walk reach:
 * player steps (StepValidator, size 1, wall/edge flags included) flood out from the npc's own
 * footprint, bounded at [RADIUS]. A region that never passes the bound and stays under
 * [ENCLOSED_MAX] tiles is ENCLOSED (a cell, a pen, a closed room): the adjacent tiles inside it
 * pass an "adjacent reach tile exists" check, but the player can't get there.
 *
 * - `BARRIER ok`: enclosed, seen from outside, and flagged across the barrier (NpcBarrierRules,
 *   from `npc_barriers.tsv` / QuestTalk.overBarrier): the engine runs EVERY op's own handler from
 *   the flag's range with line of sight, so Talk-to, Trade, Buy-* all work over the counter.
 *   Checked before the door/transport classes (the Varrock sawmill hut has a ladder).
 *   `NO-HANDLER` lists a flagged npc's client-visible ops that no script, default or interceptor
 *   handles (report only: they say "Nothing interesting happens.").
 * - `SEE-NOT-REACH`: enclosed, unflagged, and some walkable tile outside the region within
 *   [SIGHT_RANGE] tiles has line of sight to the npc. Add the printed `BARRIER-TSV` line to
 *   `npc_barriers.tsv` (a per-op ap no longer counts: every op must work across) or allowlist it
 *   in [ALLOWLIST] (`npc<TAB>x,z,level<TAB>reason`, or `npc<TAB>*<TAB>reason`; other owners'
 *   gaps as `PENDING <owner>`). Fails when neither.
 * - `BEHIND-DOOR`: seen, but with doors/gates passable (a wall loc with an Open op whose name
 *   isn't `*locked*`) the region opens or takes in the tile it is seen from: walk in through the
 *   door. Report only (a door the quest unlocks, like Elena's cell gate, lands here too).
 * - `TRANSPORT`: seen, and the region holds or touches a transport loc (Climb/Enter/Exit/Cross/
 *   Board/Jump/Squeeze/Go- op: ladders, stairs, cave exits): entered that way. Report only.
 * - `ENCLOSED`: enclosed with no sight from outside. Report only.
 * - Controls: Tracker gnome 2 (cell bars) and the Varrock Sawmill operator (hut counter) are
 *   `BARRIER ok`.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class NpcReachSweepTest {
    @Test
    fun GameTestState.`quest npcs that can be seen can be reached or have an ap trigger`() = runAdvancedGameTest {
        advanced ->
        val names = Guice.createInjector(SymbolModule).getInstance(NameMapping::class.java)
        val flags = advanced.readOnly.collision
        val los = LineValidator(flags)
        val steps = StepValidator(flags)
        val npcTypes = cacheTypes.npcs
        val bus = eventBus
        val locTypes = cacheTypes.locs
        val doors = HashSet<Long>()
        val transports = HashSet<Long>()
        forEachLoc(advanced.readOnly.locRegistry.zoneStorage()) { entity, x, z, level ->
            val type = locTypes.getOrDefault(entity.id, null) ?: return@forEachLoc
            val ops = type.op.filterNotNull()
            val name = type.internalName.orEmpty()
            if (entity.shape in 0..3 && ops.any { it.equals("Open", true) } && "locked" !in name) {
                doors += pack(x, z, level)
            }
            if (ops.any { op -> TRANSPORT_OPS.any { op.startsWith(it, ignoreCase = true) } }) {
                val width = Rotations.rotate(entity.angle, type.width, type.length)
                val length = Rotations.rotate(entity.angle, type.length, type.width)
                for (dx in 0 until width) for (dz in 0 until length) transports += pack(x + dx, z + dz, level)
            }
        }

        val spawns = worldSpawns(names.npcs)
        check(spawns.isNotEmpty()) { "No [[spawn]] npc rows read under $repoRoot" }
        val tracker2 = names.npcs["tracker2"]
        check(tracker2 == null || spawns.any { it.id == tracker2 }) { "tracker2 spawn not read" }

        val allowed =
            File(repoRoot, ALLOWLIST).takeIf { it.isFile }?.readLines()
                ?.filter { it.isNotBlank() && !it.startsWith("#") }
                ?.map { it.split('\t').take(2).joinToString("\t") }
                ?.toSet() ?: emptySet()
        val allowHits = HashSet<String>()

        val seeNotReach = ArrayList<String>()
        val apOk = ArrayList<String>()
        val noHandler = ArrayList<String>()
        val tsvLines = sortedSetOf<String>()
        val barrierRows = NpcBarriers.rows()
        val unknownBarriers = barrierRows.map { it.npc }.filter { names.npcs[it] == null }
        val barrierSeen = HashSet<String>()
        val behindDoor = ArrayList<String>()
        val transportIn = ArrayList<String>()
        val enclosed = ArrayList<String>()
        val seen = HashSet<String>()
        var questBound = 0
        var checked = 0
        for (spawn in spawns) {
            val type = npcTypes[spawn.id] ?: continue
            val ids = variantIds(type)
            val flagged = ids.any { NpcBarrierRules.range(it) > 0 }
            val owners = ids.flatMap { questOwners(bus, it, npcTypes[it]) }.toSortedSet()
            if (owners.isEmpty() && flagged) owners += ids.flatMap { allOwners(bus, it, npcTypes[it]) }
            if (owners.isEmpty() && !flagged) continue
            questBound++
            val (x, z, level) = spawn
            if (!seen.add("${spawn.id}:$x,$z,$level")) continue
            if (!flags.isZoneAllocated(x, z, level)) continue
            checked++
            val size = type.size.coerceAtLeast(1)
            val region = flood(flags, steps, footprint(x, z, level, size), x, z, size, level, null)
            if (region == null) continue // open: walkable to
            val seenFrom = sightFromOutside(flags, los, region, x, z, level, size)
            val name = type.internalName ?: "npc_${type.id}"
            val coords = "$x,$z,$level"
            val row =
                "${owners.joinToString(",")}\t$name\t$coords\tregion=${region.size} " +
                    "size=$size file=${spawn.file}"
            if (seenFrom.isEmpty()) {
                enclosed += row
                continue
            }
            if (flagged) {
                // The nearest tile it is reached from (for a test's `from = CoordGrid(...)`).
                val near = seenFrom.minBy { tile -> unpack(tile).let { (tx, tz, _) -> abs(tx - x) + abs(tz - z) } }
                val (fx, fz, _) = unpack(near)
                apOk += "$row from=$fx,$fz"
                barrierSeen += name
                for (gap in unhandledOps(bus, ids, npcTypes, CoordGrid(x, z, level))) {
                    noHandler += "$name\t$coords\t$gap"
                }
                continue
            }
            val doored = flood(flags, steps, footprint(x, z, level, size), x, z, size, level, doors)
            if (doored == null || seenFrom.any { it in doored }) {
                behindDoor += row
                continue
            }
            if (doored.any { touches(it, transports) }) {
                transportIn += row
                continue
            }
            val exact = "$name\t$coords"
            val any = "$name\t*"
            when {
                exact in allowed -> allowHits += exact
                any in allowed -> allowHits += any
                else -> {
                    seeNotReach += row
                    val ap = if (ids.any { apBound(bus, it, npcTypes[it]) }) " (has a per-op ap)" else ""
                    tsvLines += "$name\t2\t${owners.joinToString(",")}: seen across a barrier at $coords$ap"
                }
            }
        }
        seeNotReach.sort()
        apOk.sort()
        behindDoor.sort()
        transportIn.sort()
        enclosed.sort()
        noHandler.sort()
        println(
            "NPC REACH: ${spawns.size} world npc spawns, $questBound quest/shop/barrier-bound, $checked checked, " +
                "${seeNotReach.size} SEE-NOT-REACH, ${apOk.size} barrier ok, ${allowHits.size} allowlisted, " +
                "${behindDoor.size} BEHIND-DOOR, ${transportIn.size} TRANSPORT, ${enclosed.size} ENCLOSED, " +
                "${noHandler.size} NO-HANDLER ops"
        )
        for (row in seeNotReach) println("SEE-NOT-REACH\t$row")
        for (line in tsvLines) println("BARRIER-TSV\t$line")
        for (row in apOk) println("BARRIER ok\t$row")
        for (row in noHandler) println("NO-HANDLER\t$row")
        for (row in behindDoor) println("BEHIND-DOOR\t$row")
        for (row in transportIn) println("TRANSPORT\t$row")
        for (row in enclosed) println("ENCLOSED\t$row")
        for (stale in allowed - allowHits) println("STALE ALLOWLIST (fixed or moved?)\t$stale")
        for (row in barrierRows) {
            if (row.npc !in barrierSeen) println("BARRIER (not seen enclosed: a variant or open spawn)\t${row.npc}")
        }
        check(unknownBarriers.isEmpty()) { "npc_barriers.tsv names no npc type: $unknownBarriers" }
        check(checked > 0) { "No quest-bound npc spawns found." }
        // Controls: the jailed tracker (bars) and the Varrock sawmill operator (hut counter) are
        // seen, not walkable, and flagged across the barrier.
        check(tracker2 == null || apOk.any { it.contains("\ttracker2\t") }) {
            "Sweep control failed: tracker2 is not BARRIER ok"
        }
        check(apOk.any { it.contains("\tpoh_sawmill_opp\t3302,3492,0\t") }) {
            "Sweep control failed: the Varrock sawmill operator (3302,3492) is not BARRIER ok"
        }
        check(apOk.any { it.contains("\tpriestperiltrappedmonk\t") }) {
            "Sweep control failed: Drezel in his Paterdomus cell is not BARRIER ok"
        }
        check(seeNotReach.isEmpty()) {
            "Quest npcs that can be seen but not walked to (${seeNotReach.size}; owner script, npc, " +
                "coords): add the BARRIER-TSV line to npc_barriers.tsv or allowlist in $ALLOWLIST:\n" +
                seeNotReach.joinToString("\n") + "\n" + tsvLines.joinToString("\n")
        }
    }

    private data class Spawn(val x: Int, val z: Int, val level: Int, val id: Int, val file: String)

    /** The npc's own id plus its multinpc default and variants (the ids a script may be bound on). */
    private fun variantIds(type: UnpackedNpcType): Set<Int> {
        val out = LinkedHashSet<Int>()
        out += type.id
        if (type.multiNpcDefault > 0) out += type.multiNpcDefault
        for (child in type.multiNpc) {
            val id = child.toInt() and 0xFFFF
            if (id != 0xFFFF) out += id
        }
        return out
    }

    /** Quest / generic shop script simple names owning an op of npc [id] (type or content group). */
    private fun questOwners(bus: EventBus, id: Int, type: UnpackedNpcType?): List<String> =
        owners(bus, id, type) { owner -> SCOPE_PKGS.any { owner.startsWith(it) } }

    /** Every script owning an op of npc [id] (for a flagged npc outside the quest/shop scope). */
    private fun allOwners(bus: EventBus, id: Int, type: UnpackedNpcType?): List<String> =
        owners(bus, id, type) { true }

    private fun owners(
        bus: EventBus,
        id: Int,
        type: UnpackedNpcType?,
        keep: (String) -> Boolean,
    ): List<String> {
        val out = ArrayList<String>()
        for (cls in OP_EVENTS) {
            bus.ownerOf(cls, id.toLong())?.let { if (keep(it)) out += it.substringAfterLast('.') }
        }
        val group = type?.contentGroup ?: -1
        if (group > 0) {
            for (cls in CONTENT_OP_EVENTS) {
                bus.ownerOf(cls, group.toLong())?.let { if (keep(it)) out += it.substringAfterLast('.') }
            }
        }
        return out
    }

    /**
     * The client-visible op labels (slot 1-5, not Attack) of the npc [ids] that nothing handles:
     * no op/ap script on any variant id or its content group, no unimplemented or default op, no
     * OpInterceptors claim. Mirrors NpcInteractions.opTrigger's lookup without a player.
     */
    private fun unhandledOps(
        bus: EventBus,
        ids: Set<Int>,
        npcTypes: Map<Int, UnpackedNpcType>,
        coords: CoordGrid,
    ): List<String> {
        val out = ArrayList<String>()
        for (slot in 1..5) {
            val i = slot - 1
            val labelled =
                ids.mapNotNull { id -> npcTypes[id]?.let { type -> type to type.op.getOrNull(i) } }
                    .filter { (_, label) -> !label.isNullOrBlank() && !label.equals("Attack", ignoreCase = true) }
            if (labelled.isEmpty()) continue
            val scripted =
                ids.any { id ->
                    val group = npcTypes[id]?.contentGroup ?: -1
                    bus.tierOf(OP_EVENTS[i], id.toLong()) != null ||
                        bus.tierOf(AP_EVENTS[i], id.toLong()) != null ||
                        bus.tierOf(UNIMPLEMENTED_OP_EVENTS[i], id.toLong()) != null ||
                        (group > 0 && bus.tierOf(CONTENT_OP_EVENTS[i], group.toLong()) != null) ||
                        (group > 0 && bus.tierOf(CONTENT_AP_EVENTS[i], group.toLong()) != null)
                }
            val handled =
                scripted ||
                    bus.tierOf(DEFAULT_OP_EVENTS[i], -1L) != null ||
                    labelled.any { (type, _) -> OpInterceptors.auditNpc(type, coords, slot) != null }
            if (!handled) out += "op$slot=" + labelled.joinToString("/") { it.second.orEmpty() }
        }
        return out
    }

    private fun apBound(bus: EventBus, id: Int, type: UnpackedNpcType?): Boolean {
        if (AP_EVENTS.any { bus.contains(it, id.toLong()) }) return true
        val group = type?.contentGroup ?: -1
        return group > 0 && CONTENT_AP_EVENTS.any { bus.contains(it, group.toLong()) }
    }

    private fun footprint(x: Int, z: Int, level: Int, size: Int): List<Long> {
        val out = ArrayList<Long>()
        for (dx in 0 until size) for (dz in 0 until size) out += pack(x + dx, z + dz, level)
        return out
    }

    private fun touches(tile: Long, locs: Set<Long>): Boolean {
        if (tile in locs) return true
        val (tx, tz, level) = unpack(tile)
        return CARDINALS.any { (dx, dz) -> pack(tx + dx, tz + dz, level) in locs }
    }

    /**
     * The npc's walk region: player steps (size 1) flooding from [start]; `null` if it is open
     * (passes [RADIUS] around the npc or reaches [ENCLOSED_MAX] walkable tiles). With [doors], a
     * step blocked by a wall is allowed when either tile holds an openable door/gate.
     */
    private fun flood(
        flags: CollisionFlagMap,
        steps: StepValidator,
        start: List<Long>,
        x: Int,
        z: Int,
        size: Int,
        level: Int,
        doors: Set<Long>?,
    ): Set<Long>? {
        val visited = HashSet<Long>(start)
        val queue = ArrayDeque(start)
        var walkable = 0
        while (queue.isNotEmpty()) {
            val tile = queue.removeFirst()
            val (tx, tz, _) = unpack(tile)
            if (tx < x - RADIUS || tx >= x + size + RADIUS || tz < z - RADIUS || tz >= z + size + RADIUS) {
                return null
            }
            if (walkable(flags, tx, tz, level) && ++walkable >= ENCLOSED_MAX) return null
            for ((dx, dz) in CARDINALS) {
                val nx = tx + dx
                val nz = tz + dz
                val next = pack(nx, nz, level)
                if (next in visited) continue
                if (!flags.isZoneAllocated(nx, nz, level)) continue
                val stepOk = steps.canTravel(level, tx, tz, dx, dz, extraFlag = CollisionFlag.BLOCK_PLAYERS)
                val doorOk =
                    !stepOk && doors != null && (tile in doors || next in doors) && walkable(flags, nx, nz, level)
                if (!stepOk && !doorOk) continue
                visited += next
                queue.addLast(next)
            }
        }
        return visited
    }

    /**
     * The walkable tiles outside [region], within [SIGHT_RANGE] of the footprint, with line of sight
     * to the npc: the ap range check's sight test. They need not be in open space (Tracker gnome 2's
     * corridor is inside the jail building, behind its closed door).
     */
    private fun sightFromOutside(
        flags: CollisionFlagMap,
        los: LineValidator,
        region: Set<Long>,
        x: Int,
        z: Int,
        level: Int,
        size: Int,
    ): List<Long> {
        val out = ArrayList<Long>()
        for (tx in x - SIGHT_RANGE until x + size + SIGHT_RANGE) {
            for (tz in z - SIGHT_RANGE until z + size + SIGHT_RANGE) {
                if (tx in x until x + size && tz in z until z + size) continue
                val tile = pack(tx, tz, level)
                if (tile in region) continue
                if (!walkable(flags, tx, tz, level)) continue
                val sees =
                    los.hasLineOfSight(
                        level = level,
                        srcX = tx,
                        srcZ = tz,
                        destX = x,
                        destZ = z,
                        destWidth = size,
                        destLength = size,
                        extraFlag = CollisionFlag.BLOCK_PLAYERS,
                    )
                if (sees) out += tile
            }
        }
        return out
    }

    /** A tile a player can stand on (the flags the step check blocks on, besides walls). */
    private fun walkable(flags: CollisionFlagMap, x: Int, z: Int, level: Int): Boolean =
        flags.isZoneAllocated(x, z, level) && (flags[x, z, level] and TILE_BLOCKED) == 0

    private fun pack(x: Int, z: Int, level: Int): Long =
        (level.toLong() shl 32) or (x.toLong() shl 16) or z.toLong()

    private fun unpack(tile: Long): Triple<Int, Int, Int> =
        Triple(((tile shr 16) and 0xFFFF).toInt(), (tile and 0xFFFF).toInt(), (tile shr 32).toInt())

    private fun LocRegistry.zoneStorage(): LocZoneStorage {
        val field = LocRegistry::class.java.getDeclaredField("locZones")
        field.isAccessible = true
        return field.get(this) as LocZoneStorage
    }

    /** Every map + boot-spawned loc (as QuestLocReachSweepTest reads them). */
    private inline fun forEachLoc(storage: LocZoneStorage, action: (LocEntity, Int, Int, Int) -> Unit) {
        for (map in listOf(storage.mapLocs, storage.spawnedLocs)) {
            map.forEachZone { zone, zoneLocs ->
                val iter = zoneLocs.byte2IntEntrySet().iterator()
                while (iter.hasNext()) {
                    val entry = iter.next()
                    val entity = LocEntity(entry.intValue)
                    if (entity.id == LocRegistry.DELETED_LOC_ID) continue
                    val locKey = LocZoneKey(entry.byteKey)
                    action(entity, zone.x * 8 + locKey.x, zone.z * 8 + locKey.z, zone.level)
                }
            }
        }
    }

    /**
     * Every `[[spawn]]` npc row in the content resources (the TOML MapNpcSpawnCollector decodes:
     * `npc` sym name + `coords` `level_mx_mz_lx_lz`). Obj spawn files share the table name; rows
     * without `npc` are skipped.
     */
    private fun worldSpawns(npcNames: Map<String, Int>): List<Spawn> {
        val root = File(repoRoot, "content")
        val out = ArrayList<Spawn>()
        root.walkTopDown()
            .onEnter { it.name != "build" && it.name != ".gradle" }
            .filter { it.isFile && it.extension == "toml" && it.invariantSeparatorsPath.contains("/src/main/resources/") }
            .forEach { file ->
                val text = file.readText()
                if (!text.contains("[[spawn]]")) return@forEach
                val rel = file.relativeTo(repoRoot).invariantSeparatorsPath
                for (block in text.split("[[spawn]]").drop(1)) {
                    val npc = NPC_KEY.find(block)?.groupValues?.get(1) ?: continue
                    val coords = COORDS_KEY.find(block)?.groupValues?.get(1) ?: continue
                    val id = npcNames[npc] ?: continue
                    val parts = coords.split('_').map { it.toIntOrNull() ?: -1 }
                    if (parts.size != 5 || parts.any { it < 0 }) continue
                    val (level, mx, mz, lx, lz) = parts
                    out += Spawn(mx * 64 + lx, mz * 64 + lz, level, id, rel)
                }
            }
        return out
    }

    private companion object {
        const val ALLOWLIST = "content/quests/src/integration/resources/npc-reach-allowlist.tsv"
        val SCOPE_PKGS = listOf("org.rsmod.content.quests.", "org.rsmod.content.generic.shops.")
        const val RADIUS = 24
        const val ENCLOSED_MAX = 80
        const val SIGHT_RANGE = 2
        val TRANSPORT_OPS =
            listOf("climb", "enter", "exit", "cross", "board", "jump", "squeeze", "go-", "leave", "pass")
        const val TILE_BLOCKED =
            CollisionFlag.LOC or CollisionFlag.BLOCK_WALK or CollisionFlag.GROUND_DECOR or CollisionFlag.BLOCK_PLAYERS

        val CARDINALS = listOf(0 to -1, 0 to 1, -1 to 0, 1 to 0)
        val NPC_KEY = Regex("""(?m)^\s*npc\s*=\s*['"]([^'"]+)['"]""")
        val COORDS_KEY = Regex("""(?m)^\s*coords\s*=\s*['"]([^'"]+)['"]""")

        val OP_EVENTS: List<Class<*>> =
            listOf(
                NpcEvents.Op1::class.java,
                NpcEvents.Op2::class.java,
                NpcEvents.Op3::class.java,
                NpcEvents.Op4::class.java,
                NpcEvents.Op5::class.java,
            )
        val CONTENT_OP_EVENTS: List<Class<*>> =
            listOf(
                NpcContentEvents.Op1::class.java,
                NpcContentEvents.Op2::class.java,
                NpcContentEvents.Op3::class.java,
                NpcContentEvents.Op4::class.java,
                NpcContentEvents.Op5::class.java,
            )
        val UNIMPLEMENTED_OP_EVENTS: List<Class<*>> =
            listOf(
                NpcUnimplementedEvents.Op1::class.java,
                NpcUnimplementedEvents.Op2::class.java,
                NpcUnimplementedEvents.Op3::class.java,
                NpcUnimplementedEvents.Op4::class.java,
                NpcUnimplementedEvents.Op5::class.java,
            )
        val DEFAULT_OP_EVENTS: List<Class<*>> =
            listOf(
                NpcDefaultEvents.Op1::class.java,
                NpcDefaultEvents.Op2::class.java,
                NpcDefaultEvents.Op3::class.java,
                NpcDefaultEvents.Op4::class.java,
                NpcDefaultEvents.Op5::class.java,
            )
        val AP_EVENTS =
            listOf(
                NpcEvents.Ap1::class.java,
                NpcEvents.Ap2::class.java,
                NpcEvents.Ap3::class.java,
                NpcEvents.Ap4::class.java,
                NpcEvents.Ap5::class.java,
            )
        val CONTENT_AP_EVENTS =
            listOf(
                NpcContentEvents.Ap1::class.java,
                NpcContentEvents.Ap2::class.java,
                NpcContentEvents.Ap3::class.java,
                NpcContentEvents.Ap4::class.java,
                NpcContentEvents.Ap5::class.java,
            )

        val repoRoot: File =
            generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                .firstOrNull { File(it, "content/areas").isDirectory }
                ?: error("No content/areas above ${System.getProperty("user.dir")}")
    }
}
