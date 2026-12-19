package org.rsmod.content.generic.locs.ladders

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.refs.seqs
import org.rsmod.api.player.interact.LocInteractions
import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.api.player.output.GameplayLog
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.content.generic.locs.transports.LocTransports
import org.rsmod.game.entity.Player
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.map.FloorMap
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag
import org.rsmod.routefinder.reach.ReachStrategy

/**
 * Generic fallback for ladders, staircases, trapdoors and the like (Ryan: the Wizards' Tower
 * ladder down to Sedridor's basement did nothing; only a few ladder/stair types have a content
 * group).
 *
 * Any loc named like a ladder/stair/steps/trapdoor/hatch/manhole whose clicked op reads
 * "Climb-up"/"Climb-down" (or "Climb up", "Walk-up", "Go-down", ...) and that no script handles
 * (no op or ap trigger: bound ladders and quest ladders keep priority) moves the player:
 * - up: level + 1, or from an underground level-0 area (y >= 6400) to the surface (y - 6400);
 * - down: level - 1, or from the surface's level 0 underground (y + 6400, the OSRS convention).
 * A bare "Climb" asks up or down. On arrival it looks for the paired loc (one that climbs back the
 * other way) within [PAIR_RADIUS] tiles of that spot and lands on a free tile beside it; failing
 * that, the spot itself or the nearest free tile. Open air is never a landing, though the collision
 * map calls it walkable ([FloorMap]). With nowhere to stand it says so and doesn't move the player.
 *
 * Runs as an [OpInterceptors.LocOp] whose claim checks that nothing else would handle the op, like
 * the door fallback.
 */
class LadderFallback
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val locRepo: LocRepository,
    private val locInteractions: LocInteractions,
    private val collision: CollisionFlagMap,
    private val floors: FloorMap,
) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        OpInterceptors.register(Interceptor())
    }

    private inner class Interceptor : OpInterceptors.LocOp {
        override fun claims(player: Player, loc: BoundLocInfo, op: InteractionOp): Boolean {
            val type = locTypes[loc]
            if (!type.isClimbable()) return false
            val label = type.op.getOrNull(op.slot - 1) ?: return false
            if (direction(label) == null) return false
            // A recorded transport for this loc op knows the real destination: it goes first.
            if (LocTransports.near(type.id, label, loc.coords) != null) return false
            return locInteractions.opTrigger(player, loc, op, type) == null &&
                locInteractions.apTrigger(player, loc, op, type) == null
        }

        override val auditName: String = "ladder fallback"

        override fun auditCovers(type: UnpackedLocType, shape: Int, coords: CoordGrid, op: Int): Boolean {
            val label = type.op.getOrNull(op - 1) ?: return false
            if (LocTransports.near(type.id, label, coords) != null) return false
            return type.isClimbable() && direction(label) != null
        }

        override suspend fun ProtectedAccess.run(loc: BoundLocInfo, op: InteractionOp) {
            val type = locTypes[loc]
            val label = type.op.getOrNull(op.slot - 1) ?: return
            val dir = direction(label) ?: return
            if (dir != ASK) {
                climb(loc, dir)
                return
            }
            startDialogue {
                val picked = choice2("Climb-up", UP, "Climb-down", DOWN, title = "Climb up or down?")
                climb(loc, picked)
            }
        }
    }

    /** Where the ladder at [ladder] takes a player who climbs it from [here], or null if it leads nowhere. */
    public fun destination(here: CoordGrid, ladder: CoordGrid, dir: Int): CoordGrid? {
        val target =
            when {
                // The Grand Tree's ladders: "Top-Floor" / "Bottom-Floor" go all the way.
                dir == TOP -> if (here.level >= MAX_LEVEL) null else here.translateLevel(MAX_LEVEL - here.level)
                dir == BOTTOM -> if (here.level == 0) null else here.translateLevel(-here.level)
                // No surface that close to the map's edge, and the search around it would leave the map and throw.
                dir == UP && here.level == 0 && here.z in UNDERGROUND_OFFSET until UNDERGROUND_OFFSET + EDGE -> null
                dir == UP && here.level == 0 && here.z >= UNDERGROUND_OFFSET -> here.translateZ(-UNDERGROUND_OFFSET)
                dir == UP -> if (here.level >= MAX_LEVEL) null else here.translateLevel(1)
                here.level > 0 -> here.translateLevel(-1)
                // Underground already: another step down would look past the edge of the map and throw.
                here.z >= UNDERGROUND_OFFSET -> null
                else -> here.translateZ(UNDERGROUND_OFFSET)
            }
        return target?.let { passThrough(ladder, it, dir) }?.let { landing(it, dir) }
    }

    private suspend fun ProtectedAccess.climb(loc: BoundLocInfo, dir: Int) {
        val here = player.coords
        val dest = destination(here, loc.coords, dir)
        if (dest == null) {
            logger.info { "LADDER ${loc.coords}: no landing from $here (dir $dir)" }
            mes("This doesn't seem to lead anywhere.")
            return
        }
        logger.info { "LADDER loc ${loc.id} ${loc.coords} ${if (dir > 0) "up" else "down"} (no transport row): $here -> $dest" }
        GameplayLog.transport(player) { "ladder loc=${loc.id} at=${loc.coords} ${player.coords} -> $dest" }
        anim(if (dir > 0) seqs.human_reachforladder else seqs.human_pickupfloor)
        delay(1)
        telejump(dest)
    }

    /**
     * Skips floors that only hold an op-less middle section of the same ladder (Goblin Village's
     * watchtower: goblin_ladder_middle on open scaffolding, no floor): the climb carries on to the
     * level whose ladder can be climbed back. A floorless tile has no collision flags, so the
     * landing check alone would put the player in mid-air.
     */
    private fun passThrough(ladder: CoordGrid, target: CoordGrid, dir: Int): CoordGrid {
        if (dir != UP && dir != DOWN) return target
        val step = if (dir == UP) 1 else -1
        var at = target
        while (isPassThrough(ladder, at.level)) {
            val next = at.level + step
            if (next !in 0..MAX_LEVEL || !hasClimbableAt(ladder, next)) break
            at = at.translateLevel(step)
        }
        return at
    }

    private fun laddersAt(ladder: CoordGrid, level: Int): List<UnpackedLocType> =
        locRepo
            .findAll(CoordGrid(ladder.x, ladder.z, level))
            .mapNotNull { locTypes.types[it.id] }
            .filter { it.isClimbable() }
            .toList()

    private fun isPassThrough(ladder: CoordGrid, level: Int): Boolean {
        val here = laddersAt(ladder, level)
        return here.isNotEmpty() && here.none { type -> type.op.any { it != null && direction(it) != null } }
    }

    private fun hasClimbableAt(ladder: CoordGrid, level: Int): Boolean = laddersAt(ladder, level).isNotEmpty()

    /** Beside the paired loc near [target] if there is one, else [target] or the nearest free tile. */
    private fun landing(target: CoordGrid, dir: Int): CoordGrid? {
        val back = if (dir > 0) DOWN else UP
        val pair =
            nearbyLocs(target)
                .filter { info ->
                    val type = locTypes.types[info.id] ?: return@filter false
                    type.isClimbable() &&
                        type.op.any { label -> label != null && direction(label).let { it == back || it == ASK } }
                }
                .minByOrNull { it.coords.chebyshevDistance(target) }
        if (pair != null) {
            val type = locTypes.types[pair.id]
            val beside = type?.let { besideLoc(pair, it, target) }
            if (beside != null) return beside
        }
        return nearestFree(target)
    }

    private fun nearbyLocs(target: CoordGrid): List<LocInfo> {
        val centre = ZoneKey.from(target)
        val zones = (PAIR_RADIUS + 7) / 8
        val out = ArrayList<LocInfo>()
        for (dx in -zones..zones) {
            for (dz in -zones..zones) {
                for (info in locRepo.findAll(centre.translate(dx, dz))) {
                    if (info.coords.level != target.level) continue
                    if (info.coords.chebyshevDistance(target) > PAIR_RADIUS) continue
                    out += info
                }
            }
        }
        return out
    }

    /**
     * A free tile from which [loc] can be used (the engine's own reach check, so walls and the
     * loc's rotation/size/access flags count), closest to [target]. Landing there means the paired
     * staircase/ladder is clickable to climb straight back.
     */
    private fun besideLoc(loc: LocInfo, type: UnpackedLocType, target: CoordGrid): CoordGrid? {
        val span = maxOf(type.width, type.length)
        val base = loc.coords
        val tiles = ArrayList<CoordGrid>()
        for (dx in -1..span) {
            for (dz in -1..span) {
                val tile = base.translate(dx, dz)
                if (!tile.isFree()) continue
                val reached =
                    ReachStrategy.reached(
                        flags = collision,
                        level = base.level,
                        srcX = tile.x,
                        srcZ = tile.z,
                        destX = base.x,
                        destZ = base.z,
                        destWidth = type.width,
                        destLength = type.length,
                        srcSize = 1,
                        locAngle = loc.angleId,
                        locShape = loc.shapeId,
                        blockAccessFlags = type.forceApproachFlags,
                    )
                if (reached) tiles += tile
            }
        }
        return tiles.minByOrNull { it.chebyshevDistance(target) }
    }

    private fun nearestFree(target: CoordGrid): CoordGrid? {
        for (radius in 0..FREE_RADIUS) {
            for (dx in -radius..radius) {
                for (dz in -radius..radius) {
                    if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dz)) != radius) continue
                    val tile = target.translate(dx, dz)
                    if (tile.isFree()) return tile
                }
            }
        }
        return null
    }

    /** Walkable with a floor (open air has no collision flags), and (with [facing]) no wall on the tile's side that faces the loc. */
    private fun CoordGrid.isFree(facing: Int = 0): Boolean {
        // Unallocated zones are outside any loaded map square.
        if (!collision.isZoneAllocated(x, z, level)) return false
        if (!floors.hasFloor(this)) return false
        return collision[x, z, level] and (BLOCKED or facing) == 0
    }

    private fun UnpackedLocType.isClimbable(): Boolean {
        val n = name.lowercase()
        return CLIMBABLE_WORDS.any { it in n }
    }

    /** [UP], [DOWN], [ASK] for a bare "Climb", or null for any other op. */
    private fun direction(label: String): Int? {
        val l = label.trim().lowercase().replace(' ', '-')
        return when (l) {
            "climb-up", "walk-up", "go-up" -> UP
            "climb-down", "walk-down", "go-down" -> DOWN
            "climb" -> ASK
            "top-floor" -> TOP
            "bottom-floor" -> BOTTOM
            else -> null
        }
    }

    private companion object {
        const val UP = 1
        const val DOWN = -1
        const val ASK = 0
        const val TOP = 2
        const val BOTTOM = -2
        const val MAX_LEVEL = 3
        const val UNDERGROUND_OFFSET = 6400
        const val PAIR_RADIUS = 20
        /** Tiles [nearbyLocs] can look past its target: three zones. */
        const val EDGE = 24
        const val FREE_RADIUS = 3
        const val BLOCKED = CollisionFlag.BLOCK_WALK or CollisionFlag.LOC
        val CLIMBABLE_WORDS = listOf("ladder", "stair", "steps", "trapdoor", "hatch", "manhole", "rope", "vine")
    }
}
