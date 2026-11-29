package org.rsmod.content.skills.agility

import com.google.inject.Guice
import java.io.File
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.events.interact.LocEvents
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.type.symbols.name.NameMapping
import org.rsmod.events.EventBus
import org.rsmod.events.SuspendEvent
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
 * Ryan's find (Al Kharid rooftop): "Swing-across" on the tropical tree said "I can't reach that!"
 * (the tree sits behind the roof's south-edge wall). The world quest-loc sweep
 * (QuestLocReachSweepTest) applied to every agility loc: agility.tsv course obstacles and
 * shortcuts, pyramid.tsv, brimhaven.tsv and the Hallowed Sepulchre's SepLocs. A map loc that no
 * walkable tile around it reaches, but that a walkable neighbour can see, must have an ap trigger
 * (Agility AP_REACH / stepping stones: onApLocN with isWithinApRange) or an [ALLOWLIST] entry.
 * GenericObstacles' locs (every stile / low wall / fence in the game) are printed, not failed.
 */
@Execution(ExecutionMode.SAME_THREAD)
class AgilityLocReachSweepTest {
    @Test
    fun GameTestState.`agility locs are reachable where they can be seen`() = runAdvancedGameTest { advanced ->
        val names = Guice.createInjector(SymbolModule).getInstance(NameMapping::class.java)
        val flags = advanced.readOnly.collision
        val los = LineValidator(flags)
        val locTypes = cacheTypes.locs
        val bus = eventBus

        val wanted = HashMap<Int, String>()
        var unknown = 0
        for (name in AgilityCourseData.allLocNames() + sepulchreLocNames()) {
            val id = names.locs[name]
            if (id == null) {
                unknown++
                continue
            }
            wanted[id] = name
        }
        check(wanted.isNotEmpty()) { "No agility loc names resolved." }

        val seeNotReach = ArrayList<String>()
        val apCovered = ArrayList<String>()
        val allowed = ArrayList<String>()
        val unreachable = ArrayList<String>()
        val seen = HashSet<Long>()
        var checked = 0
        forEachLoc(advanced.readOnly.locRegistry.zoneStorage()) { entity, x, z, level ->
            val name = wanted[entity.id] ?: return@forEachLoc
            if (!seen.add(key(entity, x, z, level))) return@forEachLoc
            val type = locTypes.getOrDefault(entity.id, null) ?: return@forEachLoc
            if (!flags.isZoneAllocated(x, z, level)) return@forEachLoc
            checked++
            val result = classify(flags, los, type, entity, x, z, level)
            if (result == Reach.Reachable) return@forEachLoc
            val row =
                "$name\t$x,$z,$level\tshape=${entity.shape} angle=${entity.angle} size=${type.width}x${type.length} " +
                    "blockrange=${type.blockRange}"
            when {
                result == Reach.Unreachable -> unreachable += row
                bus.hasAp(entity.id) -> apCovered += row
                ALLOWLIST.keys.any { "$name\t$x,$z,$level".startsWith(it) || name == it } ->
                    allowed += "$row\t${ALLOWLIST.entries.first { "$name\t$x,$z,$level".startsWith(it.key) || name == it.key }.value}"
                else -> seeNotReach += row
            }
        }
        seeNotReach.sort()
        println(
            "AGILITY LOC REACH: ${wanted.size} agility loc ids ($unknown names without a sym), $checked map locs, " +
                "${seeNotReach.size} SEE-NOT-REACH, ${apCovered.size} ap-covered, ${allowed.size} allowlisted, " +
                "${unreachable.size} UNREACHABLE"
        )
        seeNotReach.forEach { println("SEE-NOT-REACH\t$it") }
        apCovered.forEach { println("AP-COVERED\t$it") }
        allowed.forEach { println("ALLOWLISTED\t$it") }
        unreachable.forEach { println("UNREACHABLE\t$it") }
        check(checked > 0) { "No agility locs found in the map." }
        check(seeNotReach.isEmpty()) {
            "Agility locs that can be seen but not reached (${seeNotReach.size}): add the loc to Agility " +
                "AP_REACH (onApLoc1 + isWithinApRange) or allowlist it:\n" + seeNotReach.joinToString("\n")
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
        val sources = ArrayList<Pair<Int, Int>>()
        if (shape in 0..8 && walkable(flags, x, z, level)) sources += x to z
        sources += walkable.filterNot { (tx, tz) -> corner(tx, tz, x, z, width, length) }
        val reached =
            sources.any { (tx, tz) ->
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

    private fun EventBus.hasAp(id: Int): Boolean =
        AP_EVENTS.any { @Suppress("UNCHECKED_CAST") contains(it as Class<SuspendEvent<*>>, id) }

    private fun LocRegistry.zoneStorage(): LocZoneStorage {
        val field = LocRegistry::class.java.getDeclaredField("locZones")
        field.isAccessible = true
        return field.get(this) as LocZoneStorage
    }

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

    /** `find("...")` names in the Hallowed Sepulchre's SepLocs (internal to main, read from source). */
    private fun sepulchreLocNames(): List<String> {
        val file = File(AgilityCourseData.repoRoot, SEPULCHRE_CONFIGS)
        if (!file.isFile) return emptyList()
        val text = file.readText()
        val start = text.indexOf("object SepLocs")
        if (start < 0) return emptyList()
        val open = text.indexOf('{', start)
        var depth = 0
        var end = open
        for (i in open until text.length) {
            when (text[i]) {
                '{' -> depth++
                '}' -> if (--depth == 0) {
                    end = i
                    break
                }
            }
        }
        return FIND.findAll(text.substring(open, end)).map { it.groupValues[1] }.toList()
    }

    private companion object {
        const val SEPULCHRE_CONFIGS =
            "content/skills/agility/src/main/kotlin/org/rsmod/content/skills/agility/sepulchre/SepulchreConfigs.kt"
        val FIND = Regex("""find\("([a-z0-9_]+)"[,)]""")

        val AP_EVENTS =
            listOf(
                LocEvents.Ap1::class.java,
                LocEvents.Ap2::class.java,
                LocEvents.Ap3::class.java,
                LocEvents.Ap4::class.java,
                LocEvents.Ap5::class.java,
            )

        /** `loc<TAB>x,z,level` (or a bare loc name for every instance) -> why it may stay op-only. */
        val ALLOWLIST: Map<String, String> = linkedMapOf()
    }
}
