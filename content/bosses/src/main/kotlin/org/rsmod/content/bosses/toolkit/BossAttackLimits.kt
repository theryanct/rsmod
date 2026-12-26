package org.rsmod.content.bosses.toolkit

import java.util.Collections
import java.util.IdentityHashMap
import org.rsmod.events.UnboundEvent
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.obj.ObjType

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

/**
 * A hit with `lands_if = "<name>"` of a listed boss, as it lands: his own script sets [lands] (and answers). [index] is
 * the hit's place in its `hits` (from 0); [accurate] = it got through the player's defence (else it hits 0 whatever
 * [lands] says). Not landing: no hit at all. Unanswered: it lands, with an error logged (never silently nothing).
 * [dealt], if the script sets it, is told the damage the landing hit was queued with (after the player's modifiers).
 */
public class BossHitLandsEvent(
    public val npc: Npc,
    public val target: Player,
    public val name: String,
    public val index: Int,
    public val accurate: Boolean,
) : UnboundEvent {
    public var lands: Boolean = true
    public var answered: Boolean = false
        private set
    public var dealt: ((damage: Int) -> Unit)? = null

    public fun answer(lands: Boolean) {
        this.lands = lands
        answered = true
    }
}

/**
 * `[npc] hit_hook = "<name>"`: a player's hit on him ([player], or null when its source is gone), as it is queued, for his
 * own script first. It may set [damage] (never above the hit's own, never below 0) and [armour], the `flat_armour` this
 * one hit meets (his spec's, or null without one), then answers; `flat_armour` comes after it. Unanswered: the hit
 * goes on unchanged, with an error logged (never silently nothing). The Eclipse Moon: her armour is 4 in her Clones,
 * where only melee hurts her. With `hit_hook_raises` ([raises]) it may set [damage] above the hit's own too (the
 * Leviathan's wound). [isSecondaryObj]: the hit's spell or ammo, as the hit carries it.
 */
public class BossHitOnHimEvent(
    public val npc: Npc,
    public val player: Player?,
    public val name: String,
    public val type: HitType,
    damage: Int,
    public var armour: Int?,
    public val raises: Boolean = false,
    private val secondary: (ObjType) -> Boolean = { false },
) : UnboundEvent {
    private val rolled: Int = damage
    public var damage: Int = damage
        set(value) {
            field = if (raises) maxOf(0, value) else value.coerceIn(0, maxOf(0, rolled))
        }

    public fun isSecondaryObj(type: ObjType): Boolean = secondary(type)
    public var answered: Boolean = false
        private set

    public fun answer() {
        answered = true
    }
}
