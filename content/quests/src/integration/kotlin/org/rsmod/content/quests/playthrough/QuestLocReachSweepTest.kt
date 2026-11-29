package org.rsmod.content.quests.playthrough

import com.google.inject.Guice
import java.io.File
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.type.symbols.name.NameMapping
import org.rsmod.game.loc.LocEntity
import org.rsmod.game.loc.LocZoneKey
import org.rsmod.game.map.LocZoneStorage
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.routefinder.LineValidator
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag
import org.rsmod.routefinder.reach.ReachStrategy
import org.rsmod.routefinder.util.Rotations
import org.rsmod.server.shared.module.SymbolModule

/**
 * Regression (Elemental Workshop II, 2026-11-29: the broken piping sat behind `elem2_rail_open`, a
 * wall with blockwalk but blockrange=no, so every op said "I can't reach that!" while the player
 * could see it across the rail; fixed with an ap trigger + isWithinApRange): every map loc a quest
 * binds (a `find("...")` in an `object *Locs : LocReferences`, matched on the map loc's id or any
 * of its multiloc variants) must pass the engine's reach check from some walkable tile around its
 * footprint (no corners; walls and wall decorations, shapes 0-8, also from their own tile).
 *
 * - `SEE-NOT-REACH`: no tile reaches it, but a walkable tile next to it has line of sight. This is
 *   the "use it over the counter/rail" class: bind an ap trigger (onApLoc1 / onApLocT with
 *   isWithinApRange) or allowlist it in [ALLOWLIST] (`loc<TAB>x,z,level<TAB>reason`, or
 *   `loc<TAB>*<TAB>reason` for every instance). Fails the test when not allowlisted.
 * - `UNREACHABLE`: no reach and no sight from any walkable neighbour (scenery, enclosed props,
 *   locs reached by some other means). Report only.
 *
 * Map locs come from the booted server's [LocZoneStorage] (map + boot-spawned locs), read by
 * reflection as ShortcutBindingsTest does; collision is the booted server's real map.
 */
@Execution(ExecutionMode.SAME_THREAD)
class QuestLocReachSweepTest {
    @Test
    fun GameTestState.`quest locs are reachable where they can be seen`() = runAdvancedGameTest { advanced ->
        val names = Guice.createInjector(SymbolModule).getInstance(NameMapping::class.java)
        val flags = advanced.readOnly.collision
        val los = LineValidator(flags)
        val locTypes = cacheTypes.locs

        // Quest-bound loc id -> quest packages binding it.
        val bound = HashMap<Int, MutableSet<String>>()
        var unknown = 0
        for ((pkg, locName) in questLocNames()) {
            val id = names.locs[locName]
            if (id == null) {
                unknown++
                continue
            }
            bound.getOrPut(id) { sortedSetOf() } += pkg
        }
        check(bound.isNotEmpty()) { "No quest loc references read under $repoRoot" }

        // Map loc type id -> quest packages: the type itself or any multiloc variant is bound (a
        // quest may bind the child while the map holds the multiloc base).
        val wanted = HashMap<Int, Set<String>>()
        for (type in locTypes.values) {
            val ids = listOf(type.id, type.multiLocDefault) + type.multiLoc.map { it.toInt() and 0xFFFF }
            val pkgs = ids.flatMap { bound[it].orEmpty() }.toSortedSet()
            if (pkgs.isNotEmpty()) wanted[type.id] = pkgs
        }

        val allowed =
            File(repoRoot, ALLOWLIST).takeIf { it.isFile }?.readLines()
                ?.filter { it.isNotBlank() && !it.startsWith("#") }
                ?.map { it.split('\t').take(2).joinToString("\t") }
                ?.toSet() ?: emptySet()
        val allowHits = HashSet<String>()

        val seeNotReach = ArrayList<String>()
        val unreachable = ArrayList<String>()
        val seen = HashSet<Long>()
        var checked = 0
        forEachLoc(advanced.readOnly.locRegistry.zoneStorage()) { entity, x, z, level ->
            val pkgs = wanted[entity.id] ?: return@forEachLoc
            if (!seen.add(key(entity, x, z, level))) return@forEachLoc
            val type = locTypes.getOrDefault(entity.id, null) ?: return@forEachLoc
            if (!flags.isZoneAllocated(x, z, level)) return@forEachLoc
            checked++
            val result = classify(flags, los, type, entity, x, z, level)
            if (result == Reach.Reachable) return@forEachLoc
            val name = type.internalName ?: "loc_${type.id}"
            val coords = "$x,$z,$level"
            val row =
                "${pkgs.joinToString(",")}\t$name\t$coords\tshape=${entity.shape} angle=${entity.angle} " +
                    "size=${type.width}x${type.length} blockrange=${type.blockRange}"
            when (result) {
                Reach.SeeNotReach -> {
                    val exact = "$name\t$coords"
                    val any = "$name\t*"
                    when {
                        exact in allowed -> allowHits += exact
                        any in allowed -> allowHits += any
                        else -> seeNotReach += row
                    }
                }
                else -> unreachable += row
            }
        }
        seeNotReach.sort()
        unreachable.sort()
        println(
            "QUEST LOC REACH: ${bound.size} quest loc ids ($unknown names without a sym), " +
                "$checked map locs checked, ${seeNotReach.size} SEE-NOT-REACH, " +
                "${allowHits.size} allowlisted, ${unreachable.size} UNREACHABLE"
        )
        for (row in seeNotReach) println("SEE-NOT-REACH\t$row")
        for (row in unreachable) println("UNREACHABLE\t$row")
        for (stale in allowed - allowHits) println("STALE ALLOWLIST (fixed or moved?)\t$stale")
        check(checked > 0) { "No quest-bound locs found in the map." }
        check(seeNotReach.isEmpty()) {
            "Quest locs that can be seen but not reached (${seeNotReach.size}; quest, loc, coords, " +
                "shape): bind an ap trigger (isWithinApRange) or allowlist in $ALLOWLIST:\n" +
                seeNotReach.joinToString("\n")
        }
    }

    private enum class Reach {
        Reachable,
        SeeNotReach,
        Unreachable,
    }

    private fun classify(
        flags: CollisionFlagMap,
        los: LineValidator,
        type: UnpackedLocType,
        entity: LocEntity,
        x: Int,
        z: Int,
        level: Int,
    ): Reach {
        val shape = entity.shape
        val angle = entity.angle
        val width = Rotations.rotate(angle, type.width, type.length)
        val length = Rotations.rotate(angle, type.length, type.width)
        val ring = ring(x, z, width, length)
        val walkable = ring.filter { (tx, tz) -> walkable(flags, tx, tz, level) }
        // Corners never count for reach (npcs and most locs can't be used diagonally).
        val sources = ArrayList<Pair<Int, Int>>()
        if (shape in 0..8 && walkable(flags, x, z, level)) sources += x to z
        sources += walkable.filterNot { (tx, tz) -> corner(tx, tz, x, z, width, length) }
        val reached =
            sources.any { (tx, tz) ->
                // Same arguments the engine's BoundValidator passes (unrotated size and flags).
                ReachStrategy.reached(
                    flags = flags,
                    level = level,
                    srcX = tx,
                    srcZ = tz,
                    destX = x,
                    destZ = z,
                    destWidth = type.width,
                    destLength = type.length,
                    srcSize = 1,
                    locAngle = angle,
                    locShape = shape,
                    blockAccessFlags = type.forceApproachFlags,
                )
            }
        if (reached) return Reach.Reachable
        // The interaction processor's ap-range sight check (PlayerInteractionProcessor
        // .isValidApRange -> RayCastValidator.hasLineOfSight), from any walkable tile within 1.
        val sees =
            walkable.any { (tx, tz) ->
                los.hasLineOfSight(
                    level = level,
                    srcX = tx,
                    srcZ = tz,
                    destX = x,
                    destZ = z,
                    destWidth = width,
                    destLength = length,
                    extraFlag = CollisionFlag.BLOCK_PLAYERS,
                )
            }
        return if (sees) Reach.SeeNotReach else Reach.Unreachable
    }

    /** The tiles one step outside the footprint, corners included. */
    private fun ring(x: Int, z: Int, width: Int, length: Int): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        for (dx in -1..width) {
            out += x + dx to z - 1
            out += x + dx to z + length
        }
        for (dz in 0 until length) {
            out += x - 1 to z + dz
            out += x + width to z + dz
        }
        return out
    }

    private fun corner(tx: Int, tz: Int, x: Int, z: Int, width: Int, length: Int): Boolean {
        val dx = tx - x
        val dz = tz - z
        return (dx < 0 || dx >= width) && (dz < 0 || dz >= length)
    }

    private fun walkable(flags: CollisionFlagMap, x: Int, z: Int, level: Int): Boolean =
        flags.isZoneAllocated(x, z, level) &&
            (flags[x, z, level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK)) == 0

    private fun key(entity: LocEntity, x: Int, z: Int, level: Int): Long =
        (entity.packed.toLong() shl 32) or ((level.toLong() and 0x3) shl 28) or
            ((x.toLong() and 0x3FFF) shl 14) or (z.toLong() and 0x3FFF)

    private fun LocRegistry.zoneStorage(): LocZoneStorage {
        val field = LocRegistry::class.java.getDeclaredField("locZones")
        field.isAccessible = true
        return field.get(this) as LocZoneStorage
    }

    private inline fun forEachLoc(
        storage: LocZoneStorage,
        action: (LocEntity, Int, Int, Int) -> Unit,
    ) {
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

    /** (quest package, loc sym name) for every `find("...")` inside an `object *Locs : LocReferences`. */
    private fun questLocNames(): List<Pair<String, String>> {
        val root = File(repoRoot, QUEST_SRC)
        val out = ArrayList<Pair<String, String>>()
        root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val text = file.readText()
                val pkg = file.relativeTo(root).invariantSeparatorsPath.substringBefore('/')
                for (decl in LOCS_OBJECT.findAll(text)) {
                    val body = braceBody(text, decl.range.last + 1) ?: continue
                    for (m in FIND.findAll(body)) out += pkg to m.groupValues[1]
                }
            }
        return out
    }

    /** The text between the first `{` at/after [from] and its matching `}`. */
    private fun braceBody(text: String, from: Int): String? {
        val open = text.indexOf('{', from).takeIf { it >= 0 } ?: return null
        var depth = 0
        for (i in open until text.length) {
            when (text[i]) {
                '{' -> depth++
                '}' -> if (--depth == 0) return text.substring(open + 1, i)
            }
        }
        return null
    }

    private companion object {
        const val ALLOWLIST = "content/quests/src/integration/resources/loc-reach-allowlist.tsv"
        const val QUEST_SRC = "content/quests/src/main/kotlin/org/rsmod/content/quests"
        val LOCS_OBJECT = Regex("""object\s+\w+Locs\s*:\s*LocReferences\s*\(\s*\)""")
        val FIND = Regex("""find\("([a-z0-9_]+)"[,)]""")

        val repoRoot: File =
            generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                .firstOrNull { File(it, "content/areas").isDirectory }
                ?: error("No content/areas above ${System.getProperty("user.dir")}")
    }
}
