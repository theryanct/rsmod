package org.rsmod.game.entity.util

import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.Hit

/**
 * Observes combat as it happens (Ryan 2026-12-07: combat.log, like the anim log). One listener at
 * most (content's combat log installs it at startup). A listener must be cheap and must never throw
 * into gameplay: every call site wraps it in `runCatching`.
 *
 * Call order within one attack: [accuracy] and [maxHit] (when the attack rolls them), then
 * [hitQueued] for each hit it queues. [special] marks a boss special firing; [attackDelay] a player
 * attack setting its next-attack clock.
 */
public interface CombatListener {
    /** A hit was queued on [target] (after hit modifiers: the damage it will deal). */
    public fun hitQueued(target: PathingEntity, hit: Hit, delay: Int)

    /** [source]'s accuracy roll against [target] for an attack of [style] succeeded or not. */
    public fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean)

    /** [source]'s max hit against [target] for the attack being rolled. */
    public fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int)

    /** [player] attacked and can attack again in [cycles]. */
    public fun attackDelay(player: Player, cycles: Int)

    /** [source] (a boss) fired the special [name]; [trigger] is its spec trigger table. */
    public fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>)
}

public object CombatHooks {
    @Volatile public var listener: CombatListener? = null

    public inline fun notify(block: CombatListener.() -> Unit) {
        val l = listener ?: return
        runCatching { l.block() }
    }
}
