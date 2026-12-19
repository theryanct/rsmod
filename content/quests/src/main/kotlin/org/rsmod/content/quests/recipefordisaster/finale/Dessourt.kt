package org.rsmod.content.quests.recipefordisaster.finale

import jakarta.inject.Inject
import java.util.Collections
import java.util.WeakHashMap
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.config.refs.queues
import org.rsmod.api.npc.apPlayer2
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.interact.NpcApRanges
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.script.onAiTimer
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.hit.HitType
import org.rsmod.game.interact.InteractionPlayer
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
 * and 1 attack in 5 next to you), from how far ([THROW_REACH]), that they always hit, and which
 * projectile they are. Between that one throw and reaching you he does nothing, so he can be kept away.
 *
 * He has two attack orders: the normal one ([opPlayer2]) walks up to the player and swings; the other
 * ([apPlayer2]) attacks from where he stands, and is given for one throw only.
 */
class Dessourt
@Inject
constructor(
    private val random: GameRandom,
    private val worldRepo: WorldRepository,
    private val aiInteractions: AiPlayerInteractions,
    private val deaths: FinaleDeaths,
) : PluginScript() {
    private val bananas by lazy { NpcAttackChoice.Special(SPEED) { npc, target -> bananas(npc, target) } }

    // transient: who has thrown and not reached the player since; a boss lives for one fight.
    private val thrown: MutableSet<Npc> = Collections.newSetFromMap(WeakHashMap())

    override fun ScriptContext.startup() {
        NpcAttackChoosers.register("hundred_minion4") { npc, target ->
            val close = NpcAttackChoosers.meleeReach(npc, target)
            if (close && random.of(CLOSE_THROW_ONE_IN) != 0) NpcAttackChoice.Melee else bananas
        }
        onAiTimer(RfdFinaleNpcs.dessourt) { chooseOrder(npc) }
        onNpcQueue(RfdFinaleNpcs.dessourt, queues.death) { deaths.die(this, FinaleDrops.chocolate_dust) }
    }

    /** Every tick. */
    private fun chooseOrder(npc: Npc) {
        val target = (npc.interaction as? InteractionPlayer)?.target ?: return
        if (npc.hitpoints <= 0) return
        if (NpcAttackChoosers.meleeReach(npc, target)) {
            thrown -= npc
        } else if (npc !in thrown && npc.mode == NpcMode.OpPlayer2) {
            NpcApRanges[npc] = THROW_REACH
            npc.apPlayer2(target, aiInteractions)
        }
    }

    private fun bananas(npc: Npc, target: Player) {
        npc.anim(DessourtSeqs.throw_bananas)
        npc.say("Hssssssssssss")
        val (serverDelay, _) = worldRepo.projAnim(npc, target, DessourtSpots.bananas, projanims.magic_spell).durations
        for (type in listOf(HitType.Magic, HitType.Ranged)) {
            target.queueHit(npc, maxOf(1, serverDelay), type, BANANA_HIT)
        }
        if (!NpcAttackChoosers.meleeReach(npc, target)) {
            thrown += npc
            npc.opPlayer2(target, aiInteractions)
        }
    }

    private companion object {
        const val SPEED = 3
        const val BANANA_HIT = 5
        const val CLOSE_THROW_ONE_IN = 5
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
