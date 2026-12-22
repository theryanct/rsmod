package org.rsmod.content.bosses.toolkit

import java.util.Collections
import java.util.IdentityHashMap
import org.rsmod.events.UnboundEvent
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player

/**
 * The attacks a boss's own script allows him for now, within his `[[phases]]` ones (Scurrius eating: magic, ranged,
 * bricks and rats; melee again after his tenth bite). Kept by npc, for every engine that runs him: his own script
 * needn't hold the engine's instance. A reset of his arena or a respawn clears it, for every boss the spec engine
 * runs, with `[[phases]]` or not ([BossSpecAttacks.registerLimitClear]).
 */
public object BossAttackLimits {
    private val limits: MutableMap<Npc, Set<String>> = Collections.synchronizedMap(IdentityHashMap())

    /** Only [names] of [npc]'s attacks for now, or every attack his phase allows again (null). None: he waits. */
    public fun limit(npc: Npc, names: Set<String>?) {
        if (names == null) limits.remove(npc) else limits[npc] = names
    }

    public fun of(npc: Npc): Set<String>? = limits[npc]

    /** Every boss npc named [names] (his main and variants) loses his limit. */
    internal fun clear(names: Set<String>) {
        synchronized(limits) { limits.keys.removeIf { it.type.internalName in names } }
    }
}

/**
 * A listed boss's hook [name] (a `[[phases]]` `on_enter` or a `hook` effect), for his own script: published by the boss
 * engine when nothing registered it there (a quest's boss registers its own: `QuestBossFight.start`).
 */
public class BossHookEvent(public val npc: Npc, public val target: Player, public val name: String) : UnboundEvent {
    /** Set by the script that ran it ([answer]); the engine logs an error for an event nobody answered. */
    public var answered: Boolean = false
        private set

    public fun answer() {
        answered = true
    }
}
