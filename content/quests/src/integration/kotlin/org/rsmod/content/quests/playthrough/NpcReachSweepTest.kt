package org.rsmod.content.quests.playthrough

import com.google.inject.Guice
import java.io.File
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.player.events.interact.NpcContentEvents
import org.rsmod.api.player.events.interact.NpcEvents
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.type.symbols.name.NameMapping
import org.rsmod.events.EventBus
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.routefinder.LineValidator
import org.rsmod.routefinder.StepValidator
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag
import org.rsmod.server.shared.module.SymbolModule

/**
 * Regression (Tree Gnome Village, 2026-11-29: Tracker gnome 2 sits in a jail cell behind railing
 * that is blockwalk but not blockrange, so Talk-to said "I can't reach that!" while OSRS talks to
 * him through the bars; fixed with an ap trigger + isWithinApRange). The npc twin of
 * QuestLocReachSweepTest.
 *
 * Every world npc spawn (`[[spawn]]` npc/coords in the `.toml` files under `content/<module>/src/main/resources`,
 * the files MapNpcSpawnBuilder packs) whose type, or a multinpc variant of it, has an op bound by
 * a quest script (EventBus owner under `org.rsmod.content.quests`) is checked for walk reach:
 * player steps (StepValidator, size 1, wall/edge flags included) flood out from the npc's own
 * footprint, bounded at [RADIUS]. A region that never passes the bound and stays under
 * [ENCLOSED_MAX] tiles is ENCLOSED (a cell, a pen, a closed room): the adjacent tiles inside it
 * pass an "adjacent reach tile exists" check, but the player can't get there.
 *
 * - `SEE-NOT-REACH`: enclosed, and some walkable tile outside the region (itself in open space)
 *   within [SIGHT_RANGE] tiles has line of sight to the npc. Bind an ap trigger for the op
 *   (onApNpcN / onNpcApLabel + isWithinApRange) or allowlist it in [ALLOWLIST]
 *   (`npc<TAB>x,z,level<TAB>reason`, or `npc<TAB>*<TAB>reason`). Fails when neither.
 * - `ENCLOSED`: enclosed with no sight from outside (behind a closed door, reached some other
 *   way). Report only.
 * - Ap-bound see-not-reach npcs print as `SEE-NOT-REACH (ap ok)` (Tracker gnome 2 is the control).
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
        val openCache = HashMap<Long, Boolean>()

        val seeNotReach = ArrayList<String>()
        val apOk = ArrayList<String>()
        val enclosed = ArrayList<String>()
        val seen = HashSet<String>()
        var questBound = 0
        var checked = 0
        for (spawn in spawns) {
            val type = npcTypes[spawn.id] ?: continue
            val ids = variantIds(type)
            val owners = ids.flatMap { questOwners(bus, it, npcTypes[it]) }.toSortedSet()
            if (owners.isEmpty()) continue
            questBound++
            val (x, z, level) = spawn
            if (!seen.add("${spawn.id}:$x,$z,$level")) continue
            if (!flags.isZoneAllocated(x, z, level)) continue
            checked++
            val size = type.size.coerceAtLeast(1)
            val region = region(flags, steps, x, z, level, size) ?: continue // open: walkable to
            val sees = sightFromOutside(flags, steps, los, region, x, z, level, size, openCache)
            val name = type.internalName ?: "npc_${type.id}"
            val coords = "$x,$z,$level"
            val row =
                "${owners.joinToString(",")}\t$name\t$coords\tregion=${region.size} " +
                    "size=$size file=${spawn.file}"
            if (!sees) {
                enclosed += row
                continue
            }
            val ap = ids.any { apBound(bus, it, npcTypes[it]) }
            if (ap) {
                apOk += row
                continue
            }
            val exact = "$name\t$coords"
            val any = "$name\t*"
            when {
                exact in allowed -> allowHits += exact
                any in allowed -> allowHits += any
                else -> seeNotReach += row
            }
        }
        seeNotReach.sort()
        apOk.sort()
        enclosed.sort()
        println(
            "NPC REACH: ${spawns.size} world npc spawns, $questBound quest-bound, $checked checked, " +
                "${seeNotReach.size} SEE-NOT-REACH, ${apOk.size} ap ok, ${allowHits.size} allowlisted, " +
                "${enclosed.size} ENCLOSED"
        )
        for (row in seeNotReach) println("SEE-NOT-REACH\t$row")
        for (row in apOk) println("SEE-NOT-REACH (ap ok)\t$row")
        for (row in enclosed) println("ENCLOSED\t$row")
        for (stale in allowed - allowHits) println("STALE ALLOWLIST (fixed or moved?)\t$stale")
        check(checked > 0) { "No quest-bound npc spawns found." }
        check(seeNotReach.isEmpty()) {
            "Quest npcs that can be seen but not walked to (${seeNotReach.size}; owner script, npc, " +
                "coords): bind an ap trigger (isWithinApRange) or allowlist in $ALLOWLIST:\n" +
                seeNotReach.joinToString("\n")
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

    /** Quest script simple names owning an op of npc [id] (by type or its content group). */
    private fun questOwners(bus: EventBus, id: Int, type: UnpackedNpcType?): List<String> {
        val out = ArrayList<String>()
        for (cls in OP_EVENTS) {
            bus.ownerOf(cls, id.toLong())?.let { if (it.startsWith(QUEST_PKG)) out += it.substringAfterLast('.') }
        }
        val group = type?.contentGroup ?: -1
        if (group > 0) {
            for (cls in CONTENT_OP_EVENTS) {
                bus.ownerOf(cls, group.toLong())?.let {
                    if (it.startsWith(QUEST_PKG)) out += it.substringAfterLast('.')
                }
            }
        }
        return out
    }

    private fun apBound(bus: EventBus, id: Int, type: UnpackedNpcType?): Boolean {
        if (AP_EVENTS.any { bus.contains(it, id.toLong()) }) return true
        val group = type?.contentGroup ?: -1
        return group > 0 && CONTENT_AP_EVENTS.any { bus.contains(it, group.toLong()) }
    }

    /**
     * The tiles a player could stand on in the npc's walk region, flooding with player steps from
     * the npc's footprint; `null` if the region is open (passes [RADIUS] or reaches [ENCLOSED_MAX]).
     */
    private fun region(
        flags: CollisionFlagMap,
        steps: StepValidator,
        x: Int,
        z: Int,
        level: Int,
        size: Int,
    ): Set<Long>? {
        val start = ArrayList<Long>()
        for (dx in 0 until size) for (dz in 0 until size) start += pack(x + dx, z + dz)
        return flood(flags, steps, start, x, z, size, level)
    }

    private fun flood(
        flags: CollisionFlagMap,
        steps: StepValidator,
        start: List<Long>,
        x: Int,
        z: Int,
        size: Int,
        level: Int,
    ): Set<Long>? {
        val visited = HashSet<Long>(start)
        val queue = ArrayDeque(start)
        var walkable = 0
        while (queue.isNotEmpty()) {
            val tile = queue.removeFirst()
            val tx = unpackX(tile)
            val tz = unpackZ(tile)
            if (tx < x - RADIUS || tx >= x + size + RADIUS || tz < z - RADIUS || tz >= z + size + RADIUS) {
                return null
            }
            if (walkable(flags, tx, tz, level) && ++walkable >= ENCLOSED_MAX) return null
            for ((dx, dz) in CARDINALS) {
                val nx = tx + dx
                val nz = tz + dz
                val next = pack(nx, nz)
                if (next in visited) continue
                if (!flags.isZoneAllocated(nx, nz, level)) continue
                if (!steps.canTravel(level, tx, tz, dx, dz, extraFlag = CollisionFlag.BLOCK_PLAYERS)) continue
                visited += next
                queue.addLast(next)
            }
        }
        return visited
    }

    /**
     * Whether a walkable tile outside [region], within [SIGHT_RANGE] of the footprint and itself in
     * open space (not another cell), has line of sight to the npc: the ap range check's sight test.
     */
    private fun sightFromOutside(
        flags: CollisionFlagMap,
        steps: StepValidator,
        los: LineValidator,
        region: Set<Long>,
        x: Int,
        z: Int,
        level: Int,
        size: Int,
        openCache: HashMap<Long, Boolean>,
    ): Boolean {
        for (tx in x - SIGHT_RANGE until x + size + SIGHT_RANGE) {
            for (tz in z - SIGHT_RANGE until z + size + SIGHT_RANGE) {
                if (tx in x until x + size && tz in z until z + size) continue
                val tile = pack(tx, tz)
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
                if (!sees) continue
                val open =
                    openCache.getOrPut(tile + (level.toLong() shl 40)) {
                        flood(flags, steps, listOf(tile), tx, tz, 1, level) == null
                    }
                if (open) return true
            }
        }
        return false
    }

    private fun walkable(flags: CollisionFlagMap, x: Int, z: Int, level: Int): Boolean =
        flags.isZoneAllocated(x, z, level) &&
            (flags[x, z, level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK)) == 0

    private fun pack(x: Int, z: Int): Long = (x.toLong() shl 16) or z.toLong()

    private fun unpackX(tile: Long): Int = (tile shr 16).toInt()

    private fun unpackZ(tile: Long): Int = (tile and 0xFFFF).toInt()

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
        const val QUEST_PKG = "org.rsmod.content.quests."
        const val RADIUS = 24
        const val ENCLOSED_MAX = 80
        const val SIGHT_RANGE = 2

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
