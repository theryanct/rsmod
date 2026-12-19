package org.rsmod.content.generic.locs.ladders

import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.interact.LocInteractions
import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.loc.LocZoneKey
import org.rsmod.game.map.FloorMap
import org.rsmod.game.map.LocZoneStorage
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.StepValidator
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag
import org.rsmod.routefinder.reach.ReachStrategy

/**
 * The general ladder code never leaves a player on open air, which the collision map calls walkable:
 * it says the ladder leads nowhere, and the player stays (theryanct/rsmod-backlog#1312).
 */
@Execution(ExecutionMode.SAME_THREAD)
class LadderFloorsTest {
    /** The Heart of Darkness' tower: nothing but air where these stairs come out. */
    @Test
    fun GameTestState.`stairs that lead into open air leave the player where they are`() {
        val map = mapLocs()
        val stairs = map.findAll(ZoneKey.from(TOWER_STAIRS)).first { it.coords == TOWER_STAIRS && typeOf(it)?.internalName == "vmq3_tower_stairs_start" }
        val type = checkNotNull(typeOf(stairs))
        for (dx in -4..4) for (dz in -4..4) {
            val up = TOWER_STAIRS.translate(dx, dz, 1)
            if (floors.hasFloor(up)) println("LADDER-TOWER floor at $up flags=${collision[up.x, up.z, up.level]}")
        }
        for (dx in -8..8 step 8) for (dz in -8..8 step 8) for (loc in map.findAll(ZoneKey.from(TOWER_STAIRS.translate(dx, dz, 1)))) {
            val over = typeOf(loc)
            println("LADDER-TOWER object ${over?.internalName} ${loc.coords} shape=${loc.shapeId} size=${over?.width}x${over?.length}")
        }
        val stands = sides(collision, stairs, type)
        println("LADDER-TOWER stands=$stands")
        val stand = stands.first { !floors.hasFloor(it.translateLevel(1)) }
        runGameTest(LadderFallback::class) {
            val loc = placeMapLoc(stairs.coords, type, stairs.shape, stairs.angle)
            player.teleport(stand)
            player.opLoc1(loc)
            var told = false
            repeat(5) {
                advance(ticks = 1)
                told = told || runCatching { assertMessageSent("This doesn't seem to lead anywhere.") }.isSuccess
            }
            check(player.coords == stand) { "climbed from $stand to ${player.coords}, floor there: ${floors.hasFloor(player.coords)}" }
            check(told) { "the player was not told that the stairs lead nowhere" }
        }
    }

    /**
     * Every ladder on the map that only the general code handles, from every side it can be climbed:
     * a landing on a floor stays the same, and no landing is on open air. Prints what changed.
     */
    @Test
    fun GameTestState.`no ladder on the map lands on open air and the good landings stay`() {
        val map = mapLocs()
        val climbs = ArrayList<LocInfo>()
        for (x in MAP_X step ZoneGrid.LENGTH) for (z in MAP_Z step ZoneGrid.LENGTH) for (level in 0..3) {
            for (loc in map.findAll(ZoneKey.from(CoordGrid(x, z, level)))) {
                if (typeOf(loc)?.op?.any { direction(it) != null } == true) climbs += loc
            }
        }
        runInjectedGameTest(World::class, null, LadderFallback::class) { world ->
            // The map's ladders, so the code finds the partner on the other floor.
            for (loc in climbs) world.zones.mapLocs[ZoneKey.from(loc.coords), LocZoneKey(ZoneGrid.from(loc.coords), loc.layer)] = loc.entity
            val now = world.ladders(floors)
            // An empty floor map knows no square, so it calls every tile a floor: the code as it was.
            val before = world.ladders(FloorMap())
            val changed = sortedSetOf<String>()
            val wrong = sortedSetOf<String>()
            var same = 0
            for (loc in climbs) {
                val type = checkNotNull(typeOf(loc))
                for (slot in type.op.indices) {
                    val dir = direction(type.op[slot]) ?: continue
                    if (OpInterceptors.auditLoc(type, loc.entity.shape, loc.coords, slot + 1) != "ladder fallback") continue
                    for (stand in sides(collision, loc, type)) {
                        val old = before.destination(stand, loc.coords, dir)
                        val new = now.destination(stand, loc.coords, dir)
                        val what = "${type.internalName} ${loc.coords} ${type.op[slot]}: $old -> $new"
                        if (new != null && !floors.hasFloor(new)) wrong += "AIR $what"
                        if (old == null || floors.hasFloor(old)) {
                            if (new == old) same++ else wrong += "MOVED $what"
                        } else {
                            changed += "$what | on foot from the old landing: ${floorNear(collision, floors, old)}"
                        }
                    }
                }
            }
            println("LADDER-FLOORS ladders=${climbs.size} same=$same changed=${changed.size} wrong=${wrong.size}")
            changed.forEach { println("LADDER-CHANGED $it") }
            check(wrong.isEmpty()) { "${wrong.size} wrong landings:\n" + wrong.joinToString("\n") }
            check(same >= 300 && changed.size >= 100) { "the sweep saw too little: same=$same changed=${changed.size}" }
        }
    }

    private fun World.ladders(floors: FloorMap) = LadderFallback(types, repo, interactions, flags, floors)

    /** The nearest tile with a floor that can be walked to from [from], which is open air; null if there is none. */
    private fun floorNear(flags: CollisionFlagMap, floors: FloorMap, from: CoordGrid): String? {
        val steps = StepValidator(flags)
        val seen = hashMapOf(from to 0)
        val queue = ArrayDeque(listOf(from))
        while (queue.isNotEmpty()) {
            val at = queue.removeFirst()
            val far = seen.getValue(at)
            if (floors.hasFloor(at)) return "$at after $far steps"
            if (far == WALK) continue
            for ((dx, dz) in SIDES) {
                val next = at.translate(dx, dz)
                if (next in seen || !flags.isZoneAllocated(next.x, next.z, next.level)) continue
                if (!steps.canTravel(at.level, at.x, at.z, dx, dz)) continue
                seen[next] = far + 1
                queue += next
            }
        }
        return null
    }

    /** The free tiles with a floor from which [loc] can be clicked. */
    private fun GameTestState.sides(flags: CollisionFlagMap, loc: LocInfo, type: UnpackedLocType): List<CoordGrid> {
        val span = maxOf(type.width, type.length)
        val at = loc.coords
        return (-1..span).flatMap { dx -> (-1..span).map { dz -> at.translate(dx, dz) } }.filter { tile ->
            flags.isZoneAllocated(tile.x, tile.z, tile.level) &&
                flags[tile.x, tile.z, tile.level] and BLOCKED == 0 &&
                floors.hasFloor(tile) &&
                ReachStrategy.reached(
                    flags = flags,
                    level = at.level,
                    srcX = tile.x,
                    srcZ = tile.z,
                    destX = at.x,
                    destZ = at.z,
                    destWidth = type.width,
                    destLength = type.length,
                    srcSize = 1,
                    locAngle = loc.angleId,
                    locShape = loc.shapeId,
                    blockAccessFlags = type.forceApproachFlags,
                )
        }
    }

    private fun GameTestState.mapLocs(): LocRegistry {
        var registry: LocRegistry? = null
        runAdvancedGameTest { advanced -> registry = advanced.readOnly.locRegistry }
        return checkNotNull(registry) { "no real map" }
    }

    private fun GameTestState.typeOf(loc: LocInfo): UnpackedLocType? = cacheTypes.locs.types[loc.id]

    private fun direction(label: String?): Int? =
        when (label?.trim()?.lowercase()?.replace(' ', '-')) {
            "climb-up", "walk-up", "go-up" -> 1
            "climb-down", "walk-down", "go-down" -> -1
            else -> null
        }

    class World
    @Inject
    constructor(
        val zones: LocZoneStorage,
        val types: LocTypeList,
        val repo: LocRepository,
        val interactions: LocInteractions,
        val flags: CollisionFlagMap,
    )

    private companion object {
        val TOWER_STAIRS = CoordGrid(1635, 3221, 0)
        val MAP_X = 1024..4287
        val MAP_Z = 1984..12735
        val SIDES = listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)
        const val WALK = 40
        const val BLOCKED = CollisionFlag.BLOCK_WALK or CollisionFlag.LOC
    }
}
