package org.rsmod.content.quests.recipefordisaster.finale

import jakarta.inject.Inject
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.config.refs.queues
import org.rsmod.api.npc.apPlayer2
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.interact.NpcApRanges
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onAiTimer
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.interact.InteractionPlayer
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Agrith-Na-Na, the finale's first boss.
 *
 * OSRS Wiki "Agrith-Na-Na": crush and magic, up to 16 with both, every 4 ticks; against a player who keeps
 * away "he will attempt to get into melee range while his teleport wastes one of his attack cycles". Wiki "Agrith-Na-Na (Nightmare Zone)": he "can teleport
 * the player to himself when they are out of melee range". Quest Helper: "He uses magic at ranged, and melee up
 * close".
 *
 * Authored (not Wiki): that he walks up between his attacks and stops for each, from how far ([CAST_REACH]),
 * 1 attack in 3 from afar being the teleport, the tile it takes the player to (the nearest one beside him),
 * and the spell's look (the cache's own `agrith_nana_ranged`, landing as a fire blast).
 *
 * As Dessourt he has two attack orders: the normal one walks up to the player and swings, the other attacks
 * from where he stands.
 */
class AgrithNaNa
@Inject
constructor(
    private val random: GameRandom,
    private val collision: CollisionFlagMap,
    private val aiInteractions: AiPlayerInteractions,
    private val deaths: FinaleDeaths,
) : PluginScript() {
    private val cast by lazy {
        NpcAttackChoice.Magic(
            maxHit = AgrithRules.MAX_SPELL,
            speed = AgrithRules.SPEED,
            anim = FinaleSeqs.agrith_cast,
            impact = AgrithSpots.fireblast_impact,
            travel = AgrithSpots.bananas,
        )
    }
    private val pull by lazy { NpcAttackChoice.Special(AgrithRules.SPEED) { npc, target -> pull(npc, target) } }

    override fun ScriptContext.startup() {
        NpcAttackChoosers.register("hundred_minion1") { npc, target ->
            when {
                NpcAttackChoosers.meleeReach(npc, target) -> NpcAttackChoice.Melee
                AgrithRules.pulls { random.of(it) } -> pull
                else -> cast
            }
        }
        onAiTimer(RfdFinaleNpcs.agrith) { chooseOrder(npc) }
        onNpcQueue(RfdFinaleNpcs.agrith, queues.death) { deaths.die(this, AgrithRules.drop) }
    }

    /** Every tick. The order to attack from afar comes a tick early, so the attack itself isn't late. */
    private fun chooseOrder(npc: Npc) {
        val target = (npc.interaction as? InteractionPlayer)?.target ?: return
        if (npc.hitpoints <= 0) return
        val ready = npc.actionDelay <= npc.currentMapClock + 1
        val fromAfar = ready && !NpcAttackChoosers.meleeReach(npc, target)
        if (fromAfar && npc.mode == NpcMode.OpPlayer2) {
            NpcApRanges[npc] = CAST_REACH
            npc.apPlayer2(target, aiInteractions)
        } else if (!fromAfar && npc.mode == NpcMode.ApPlayer2) {
            npc.opPlayer2(target, aiInteractions)
        }
    }

    private fun pull(npc: Npc, target: Player) {
        npc.anim(FinaleSeqs.agrith_cast)
        val tile = AgrithRules.beside(npc.coords, npc.visType.size, target.coords).firstOrNull(::free) ?: return
        PathingEntityCommon.telejump(target, collision, tile)
    }

    private fun free(tile: CoordGrid): Boolean =
        RfdFinale.inArena(tile) && collision[tile.x, tile.z, tile.level] and BLOCKED == 0

    private companion object {
        const val CAST_REACH = 10
        const val BLOCKED = CollisionFlag.BLOCK_WALK or CollisionFlag.LOC
    }
}

internal object AgrithSpots : SpotanimReferences() {
    val bananas = find("agrith_nana_ranged")
    val fireblast_impact = find("fireblast_impact")
}
