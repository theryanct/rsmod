package org.rsmod.content.generic.locs.transports

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import kotlin.math.abs
import kotlin.math.sign
import org.rsmod.api.player.interact.LocInteractions
import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.game.entity.Player
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * "Cross" on ship gangplanks that neither a script nor `loc_transports.tsv` handles. A gangplank
 * comes as a pair: the dock half and the ship half one level up (or down), a tile apart. Crossing
 * goes over the partner half and lands two tiles past it on its level (the nearest free tile;
 * Shortest Path's recorded gangplanks move the player 3 tiles the same way). A gangplank with no
 * partner half nearby is left alone, so `::unboundops` keeps listing it.
 */
class GangplankFallback
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val locRepo: LocRepository,
    private val locInteractions: LocInteractions,
) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        OpInterceptors.register(Interceptor())
    }

    private fun isGangplankCross(type: UnpackedLocType, op: Int): Boolean =
        type.name.equals(NAME, ignoreCase = true) &&
            type.op.getOrNull(op - 1).equals(LABEL, ignoreCase = true)

    /** The other half's coords: a gangplank loc on the level above/below within [REACH] tiles. */
    private fun partner(at: CoordGrid): CoordGrid? {
        var best: CoordGrid? = null
        for (dl in intArrayOf(1, -1)) {
            val level = at.level + dl
            if (level !in 0..3) continue
            for (dx in -REACH..REACH) {
                for (dz in -REACH..REACH) {
                    val tile = CoordGrid(at.x + dx, at.z + dz, level)
                    val found =
                        locRepo.findAll(tile).any { locTypes[it].name.equals(NAME, ignoreCase = true) }
                    if (!found) continue
                    if (best == null || at.chebyshevDistance(tile) < at.chebyshevDistance(best)) {
                        best = tile
                    }
                }
            }
        }
        return best
    }

    private inner class Interceptor : OpInterceptors.LocOp {
        override val auditName: String = "gangplank"

        override fun auditCovers(type: UnpackedLocType, shape: Int, coords: CoordGrid, op: Int): Boolean =
            isGangplankCross(type, op) &&
                LocTransports.near(type.id, LABEL, coords) == null &&
                partner(coords) != null

        override fun claims(player: Player, loc: BoundLocInfo, op: InteractionOp): Boolean {
            val type = locTypes[loc]
            if (!isGangplankCross(type, op.slot)) return false
            if (LocTransports.near(type.id, LABEL, loc.coords) != null) return false
            if (partner(loc.coords) == null) return false
            return locInteractions.opTrigger(player, loc, op, type) == null &&
                locInteractions.apTrigger(player, loc, op, type) == null
        }

        override suspend fun ProtectedAccess.run(loc: BoundLocInfo, op: InteractionOp) {
            val other = partner(loc.coords) ?: return
            var dx = (other.x - loc.coords.x).sign
            var dz = (other.z - loc.coords.z).sign
            if (dx == 0 && dz == 0) {
                // Halves stacked on one tile: keep walking the way the player faces the plank.
                val px = loc.coords.x - player.coords.x
                val pz = loc.coords.z - player.coords.z
                if (abs(px) >= abs(pz)) dx = px.sign else dz = pz.sign
            }
            val dest = CoordGrid(other.x + dx * LAND, other.z + dz * LAND, other.level)
            logger.info { "GENERIC-LOC gangplank ${locTypes[loc].id} at ${loc.coords}: ${player.coords} -> $dest" }
            delay(1)
            telejumpNear(dest, radius = 2)
        }
    }

    private companion object {
        const val NAME = "Gangplank"
        const val LABEL = "Cross"
        const val REACH = 2
        const val LAND = 2
    }
}
