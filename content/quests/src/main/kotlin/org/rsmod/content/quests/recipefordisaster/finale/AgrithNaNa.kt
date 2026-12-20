package org.rsmod.content.quests.recipefordisaster.finale

import jakarta.inject.Inject
import org.rsmod.api.config.refs.queues
import org.rsmod.api.script.onNpcQueue
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Agrith-Na-Na, the finale's first boss. His fight is content/bosses/specs/agrith_na_na.toml; where his teleport
 * takes the player is kept here, because it may not leave the arena.
 */
class AgrithNaNa
@Inject
constructor(
    private val fight: QuestBossFight,
    private val collision: CollisionFlagMap,
    private val deaths: FinaleDeaths,
) : PluginScript() {
    override fun ScriptContext.startup() {
        fight.start(this, "agrith_na_na", hooks = mapOf("pull_beside_him" to { npc, target -> pull(npc, target) }))
        onNpcQueue(RfdFinaleNpcs.agrith, queues.death) { deaths.die(this, FinaleLoot.agrith) }
    }

    private fun pull(npc: Npc, target: Player) {
        val tile = beside(npc.coords, npc.visType.size, target.coords).firstOrNull(::free) ?: return
        PathingEntityCommon.telejump(target, collision, tile)
    }

    private fun free(tile: CoordGrid): Boolean =
        RfdFinale.inArena(tile) && collision[tile.x, tile.z, tile.level] and BLOCKED == 0

    internal companion object {
        private const val BLOCKED = CollisionFlag.BLOCK_WALK or CollisionFlag.LOC

        /** The tiles in melee reach of a [size] wide boss at [boss] (its south-west tile), nearest to [from] first. */
        fun beside(boss: CoordGrid, size: Int, from: CoordGrid): List<CoordGrid> =
            (0 until size)
                .flatMap { listOf(boss.translate(-1, it), boss.translate(size, it), boss.translate(it, -1), boss.translate(it, size)) }
                .sortedBy { it.chebyshevDistance(from) }
    }
}
