package org.rsmod.content.quests.recipefordisaster.finale

import jakarta.inject.Inject
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.npc.interact.NpcApRanges
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Dessourt, the finale's fourth boss.
 *
 * OSRS Wiki "Dessourt": a fast melee attack of up to 19 (every 3 ticks), and bananas that fly at the
 * player while he says "Hssssssssssss" and take 5 hitpoints. Wiki "Dessourt (Nightmare Zone)": like the
 * quest's, they are a magic and a ranged attack at once, each hitting 5.
 *
 * Authored (not Wiki): when he throws them (once as you get away from him, before he comes after you,
 * and 1 attack in 5 next to you), that they always hit, and which projectile they are.
 */
class Dessourt
@Inject
constructor(private val random: GameRandom, private val worldRepo: WorldRepository) : PluginScript() {
    private val bananas by lazy { NpcAttackChoice.Special(SPEED) { npc, target -> bananas(npc, target) } }

    override fun ScriptContext.startup() {
        NpcAttackChoosers.register("hundred_minion4") { npc, target ->
            if (NpcAttackChoosers.meleeReach(npc, target)) {
                // The next time the player gets away he throws first.
                setReach(npc, THROW_REACH)
                if (random.of(CLOSE_THROW_ONE_IN) == 0) bananas else NpcAttackChoice.Melee
            } else {
                bananas
            }
        }
    }

    private fun bananas(npc: Npc, target: Player) {
        npc.anim(DessourtSeqs.throw_bananas)
        npc.say("Hssssssssssss")
        val (serverDelay, _) = worldRepo.projAnim(npc, target, DessourtSpots.bananas, projanims.magic_spell).durations
        for (type in listOf(HitType.Magic, HitType.Ranged)) {
            target.queueHit(npc, maxOf(1, serverDelay), type, BANANA_HIT)
        }
        if (!NpcAttackChoosers.meleeReach(npc, target)) setReach(npc, 1)
    }

    /** As Obor's: kept for the interaction his mode rebuilds each tick, and set on the live one. */
    private fun setReach(npc: Npc, range: Int) {
        NpcApRanges[npc] = range
        npc.interaction?.apRange = range
    }

    private companion object {
        const val SPEED = 3
        const val BANANA_HIT = 5
        const val CLOSE_THROW_ONE_IN = 5
        /** The same as his row in npc_hybrid.tsv. */
        const val THROW_REACH = 10
    }
}

internal object DessourtSeqs : SeqReferences() {
    val throw_bananas = find("dessourt_tot_attack")
}

internal object DessourtSpots : SpotanimReferences() {
    /** The cache has no banana projectile by name; this one sits with the finale's other projectiles. */
    val bananas = find("berty_sweet")
}
