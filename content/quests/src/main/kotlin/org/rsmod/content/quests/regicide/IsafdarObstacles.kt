package org.rsmod.content.quests.regicide

import jakarta.inject.Inject
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.map.collision.isZoneValid
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.seq.SeqType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Isafdar's forest obstacles (OSRS Wiki "Isafdar", Regicide quick guide): "Dense forest" (Enter),
 * the leaves over a pit (Jump), sticks (Pass), tripwires (Step-over) and the Iorwerth Camp log
 * balance (Cross; only its start pieces have the op). Each moves the player
 * across the obstacle to the far side from where they stand: the obstacle is the clicked loc's
 * footprint grown over touching locs of the same kind (a pit is nine 1x1 leaves), crossed along
 * the axis the player is outside it on, landing on the first walkable tile past it.
 *
 * Simplified (as Underground Pass's traps): no trap damage or Agility failure; the arrow traps,
 * log swings and spear walls are scenery.
 */
class IsafdarObstacles
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val locRepo: LocRepository,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    override fun ScriptContext.startup() {
        for (kind in IsafdarObstacleKind.entries) {
            val family = kind.locs().map { it.id }.toSet()
            // Only types with a first op (the log's middle pieces have none; they still join the family).
            for (loc in kind.locs()) {
                if (locTypes[loc].op.getOrNull(0) == null) continue
                onOpLoc1(loc) { cross(it, family, kind) }
            }
        }
    }

    private suspend fun ProtectedAccess.cross(loc: BoundLocInfo, family: Set<Int>, kind: IsafdarObstacleKind) {
        val box = obstacleBox(loc, family)
        val here = player.coords
        val dest = landing(box, here)
        if (dest == null) {
            mes("You can't find a way through here.") // Authored (not Wiki).
            return
        }
        anim(kind.seq())
        delay(CROSS_TICKS)
        resetAnim()
        telejump(dest, collision)
        crossed?.invoke(this, dest)
    }

    /** Tiles of the clicked loc and every touching same-kind loc, as (minX, minZ, maxX, maxZ). */
    private fun obstacleBox(loc: BoundLocInfo, family: Set<Int>): IntArray {
        val level = loc.coords.level
        val seen = HashSet<Long>()
        val tiles = ArrayDeque<CoordGrid>()
        fun addFootprint(origin: CoordGrid, w: Int, l: Int) {
            for (dx in 0 until w) for (dz in 0 until l) {
                val t = origin.translate(dx, dz)
                if (seen.add(key(t))) tiles.addLast(t)
            }
        }
        addFootprint(loc.coords, loc.width, loc.length)
        val box = intArrayOf(loc.coords.x, loc.coords.z, loc.coords.x, loc.coords.z)
        val checked = HashSet<Long>()
        while (tiles.isNotEmpty() && seen.size < MAX_TILES) {
            val t = tiles.removeFirst()
            box[0] = minOf(box[0], t.x)
            box[1] = minOf(box[1], t.z)
            box[2] = maxOf(box[2], t.x)
            box[3] = maxOf(box[3], t.z)
            for (dx in -1..1) for (dz in -1..1) {
                val n = CoordGrid(t.x + dx, t.z + dz, level)
                if (!checked.add(key(n))) continue
                for (other in locRepo.findAll(n)) {
                    if (other.id !in family) continue
                    val type = locTypes[other]
                    val turned = other.entity.angle == LocAngle.North.id || other.entity.angle == LocAngle.South.id
                    val w = if (turned) type.length else type.width
                    val l = if (turned) type.width else type.length
                    addFootprint(other.coords, w, l)
                }
            }
        }
        return box
    }

    /** The first walkable tile past [box] on the far side from [from], or null. */
    private fun landing(box: IntArray, from: CoordGrid): CoordGrid? {
        val (minX, minZ, maxX, maxZ) = box.toList()
        val outsideX = from.x < minX || from.x > maxX
        val candidates =
            if (outsideX) {
                val z = from.z.coerceIn(minZ, maxZ)
                val step = if (from.x < minX) 1 else -1
                val start = if (from.x < minX) maxX + 1 else minX - 1
                (0..SEARCH).map { CoordGrid(start + it * step, z, from.level) } +
                    (minZ..maxZ).map { CoordGrid(start, it, from.level) }
            } else {
                val x = from.x.coerceIn(minX, maxX)
                val step = if (from.z < minZ) 1 else -1
                val start = if (from.z < minZ) maxZ + 1 else minZ - 1
                (0..SEARCH).map { CoordGrid(x, start + it * step, from.level) } +
                    (minX..maxX).map { CoordGrid(it, start, from.level) }
            }
        return candidates.firstOrNull { walkable(it) }
    }

    private fun walkable(c: CoordGrid): Boolean =
        collision.isZoneValid(c) && collision[c.x, c.z, c.level] and BLOCKING == 0

    private fun key(c: CoordGrid): Long = (c.x.toLong() shl 20) or c.z.toLong()

    companion object {
        /** Regicide's hook after a crossing (the Tyras guard past the tracks' dense forest). */
        var crossed: (ProtectedAccess.(CoordGrid) -> Unit)? = null

        private const val CROSS_TICKS = 2
        private const val SEARCH = 2
        private const val MAX_TILES = 40
        private val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}

/** The obstacle kinds: their locs (by cache name) and the crossing animation. */
internal enum class IsafdarObstacleKind {
    DenseForest,
    Leaves,
    Sticks,
    Tripwire,
    LogBalance;

    fun locs(): List<LocType> =
        when (this) {
            DenseForest -> IsafdarLocs.dense_forest
            Leaves -> IsafdarLocs.leaves
            Sticks -> IsafdarLocs.sticks
            Tripwire -> IsafdarLocs.tripwire
            LogBalance -> IsafdarLocs.log_balance
        }

    fun seq(): SeqType = if (this == DenseForest) IsafdarSeqs.tight_fit else IsafdarSeqs.step_over
}

internal object IsafdarLocs : LocReferences() {
    val dense_forest =
        listOf(
            find("regicide_cross_over1"),
            find("regicide_cross_over2"),
            find("regicide_cross_over3"),
            find("regicide_cross_over1_tyras_camp"),
            find("regicide_cross_over2_tyras_camp"),
        )
    val leaves = listOf(find("regicide_pitfall_corner"), find("regicide_pitfall_mid"), find("regicide_pitfall_side"))
    val sticks = listOf(find("regicide_trap_woodspring"))
    val tripwire = listOf(find("regicide_trap_tripwire"))
    /** The Iorwerth Camp log over the river (QH: Cross at 2201,3237 / 2197,3237). */
    val log_balance =
        listOf(
            find("regicide_logbalance1_start"),
            find("regicide_logbalance2_start"),
            find("regicide_logbalance3_start"),
            find("regicide_logbalance1"),
            find("regicide_logbalance2"),
        )
}

internal object IsafdarSeqs : SeqReferences() {
    val step_over = find("regicide_stepover")
    val tight_fit = find("regicide_tightfit")
}
