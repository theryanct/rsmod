package org.rsmod.content.bosses.toolkit

import org.rsmod.api.combat.commons.npc.combatDefaultRetaliateOp
import org.rsmod.api.config.refs.queues
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.script.onNpcQueue
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcType
import org.rsmod.plugin.scripts.ScriptContext

/**
 * A boss that makes no attack for a while (a special, a phase): a finite hold renewed each tick while it lasts, and
 * his retaliation held until it ends. Never `actionDelay = Int.MAX_VALUE`: a player's hit queues a retaliation, which
 * resets the attack delay and swings at once.
 */
internal object BossHolds {
    /** Ticks of one hold: renew it every tick while [holdRetaliation]'s `held` is true. */
    const val HOLD_TICKS: Int = 2

    /** Holds [npc]'s attacks until [now] + [ticks] at least. */
    fun hold(npc: Npc, now: Int, ticks: Int = HOLD_TICKS) {
        npc.actionDelay = maxOf(npc.actionDelay, now + ticks)
    }

    /** [type] answers a player's hit only once [held] is false: until then the retaliation waits a tick at a time. */
    fun holdRetaliation(script: ScriptContext, type: NpcType, ai: AiPlayerInteractions, held: (Npc) -> Boolean) {
        script.onNpcQueue(type, queues.com_retaliate_player) {
            if (held(npc)) npc.queue(queues.com_retaliate_player, 1) else npc.combatDefaultRetaliateOp(ai)
        }
    }
}
