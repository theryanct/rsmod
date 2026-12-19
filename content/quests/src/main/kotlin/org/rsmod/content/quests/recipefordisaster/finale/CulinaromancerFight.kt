package org.rsmod.content.quests.recipefordisaster.finale

import jakarta.inject.Inject
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.config.refs.queues
import org.rsmod.api.config.refs.seqs
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Culinaromancer himself, the finale's last boss (OSRS Wiki): melee up to 11 next to you, and
 * from afar a spell of up to 25 that lands one time in three whatever you wear. Authored: the spell's
 * look (a fire blast) and its speed, the same as his melee.
 */
class CulinaromancerFight
@Inject
constructor(
    private val random: GameRandom,
    private val worldRepo: WorldRepository,
    private val deaths: FinaleDeaths,
) : PluginScript() {
    private val spell by lazy {
        NpcAttackChoice.Special(CulinaromancerRules.SPEED) { npc, target -> cast(npc, target) }
    }

    override fun ScriptContext.startup() {
        NpcAttackChoosers.register("hundred_culinaromancer_final") { npc, target ->
            if (NpcAttackChoosers.meleeReach(npc, target)) NpcAttackChoice.Melee else spell
        }
        onNpcQueue(RfdFinaleNpcs.culinaromancer, queues.death) { deaths.die(this, CulinaromancerRules.drop) }
    }

    private fun cast(npc: Npc, target: Player) {
        npc.anim(seqs.human_caststrike)
        val (serverDelay, clientDelay) =
            worldRepo.projAnim(npc, target, FinaleSpots.fireblast_travel, projanims.magic_spell).durations
        val lands = CulinaromancerRules.lands { random.of(it) }
        val damage = if (lands) random.of(0..CulinaromancerRules.MAX_SPELL) else 0
        target.spotanim(if (lands) FinaleSpots.fireblast_impact else FinaleSpots.splash, delay = clientDelay, height = 124)
        target.queueHit(npc, maxOf(1, serverDelay), HitType.Magic, damage)
    }
}

internal object FinaleSpots : SpotanimReferences() {
    val fireblast_travel = find("fireblast_travel")
    val fireblast_impact = find("fireblast_impact")
    val splash = find("failedspell_impact")
}
