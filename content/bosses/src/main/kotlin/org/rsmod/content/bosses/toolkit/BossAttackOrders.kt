package org.rsmod.content.bosses.toolkit

import jakarta.inject.Inject
import java.util.Collections
import java.util.WeakHashMap
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.npc.apPlayer2
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.interact.NpcApRanges
import org.rsmod.api.npc.opPlayer2
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.interact.InteractionPlayer
import org.rsmod.map.CoordGrid

/**
 * A spec's `from_afar`: when the boss stops to attack from where he stands, and when he comes after the player.
 *
 * An npc has two attack orders: the normal one ([opPlayer2]) walks up to the player, the other ([apPlayer2])
 * attacks from where it stands. [everyTick] and [afterAttack] give one or the other.
 */
public class BossAttackOrders @Inject constructor(private val aiInteractions: AiPlayerInteractions) {
    // transient: who has made his one attack and not reached the player since; a boss lives for one fight.
    private val done: MutableSet<Npc> = Collections.newSetFromMap(WeakHashMap())

    private class Seen(val at: CoordGrid, var moved: Boolean = false)

    // transient: where each boss with `stands_until_moved` first saw the player.
    private val seen: MutableMap<Npc, Seen> = WeakHashMap()

    /** `stands_until_moved`: whether [target] is still where he first saw them. Once they have left, he never stands again. */
    private fun stands(spec: BossSpec, npc: Npc, target: Player): Boolean {
        if (!spec.npc.standsUntilMoved) return false
        val first = seen.getOrPut(npc) { Seen(target.coords) }
        if (target.coords != first.at) first.moved = true
        return !first.moved
    }

    public fun everyTick(spec: BossSpec, npc: Npc) {
        val target = (npc.interaction as? InteractionPlayer)?.target ?: return
        if (npc.hitpoints <= 0) return
        val close = NpcAttackChoosers.meleeReach(npc, target)
        when (spec.npc.fromAfar) {
            EVERY_ATTACK -> {
                // The order comes a tick early, so the attack itself isn't late.
                val stop = stands(spec, npc, target) || (!close && npc.actionDelay <= npc.currentMapClock + 1)
                if (stop && npc.mode == NpcMode.OpPlayer2) {
                    stand(spec, npc, target)
                } else if (!stop && npc.mode == NpcMode.ApPlayer2) {
                    npc.opPlayer2(target, aiInteractions)
                }
            }
            ONCE ->
                if (close) {
                    done -= npc
                } else if (npc !in done && npc.mode == NpcMode.OpPlayer2) {
                    stand(spec, npc, target)
                }
        }
    }

    /** After an attack that an `immediate` special makes. */
    public fun afterAttack(spec: BossSpec, npc: Npc, target: Player) {
        if (spec.npc.fromAfar != ONCE || NpcAttackChoosers.meleeReach(npc, target)) return
        done += npc
        npc.opPlayer2(target, aiInteractions)
    }

    private fun stand(spec: BossSpec, npc: Npc, target: Player) {
        NpcApRanges[npc] = BossAttackRules.rangeFromAfar(spec)
        npc.apPlayer2(target, aiInteractions)
    }

    internal companion object {
        const val EVERY_ATTACK = "every_attack"
        const val ONCE = "once"
    }
}
