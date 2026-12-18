package org.rsmod.api.npc.freeze

import org.rsmod.api.config.refs.params
import org.rsmod.game.entity.Npc

/**
 * Freeze (OSRS Wiki "Freeze"; also bind / entangle / root) on an npc: it cannot walk for [ticks],
 * but still attacks, then is immune to freezes for [immunityTicks] (5 for most sources). Freeze
 * resistance (npc param `freeze_resistance`, a percent from the Wiki) shortens the freeze; 100 makes
 * the npc immune. The Wiki gives no rounding for partial resistance: the duration is rounded down
 * (rounding unsourced).
 *
 * The Wiki's 10-tile source range rule is for PvP only, so an npc freeze has no source range.
 *
 * Returns false (nothing happens) when the npc is immune, already frozen or still in its immunity.
 */
public fun Npc.freeze(ticks: Int, immunityTicks: Int = NPC_FREEZE_IMMUNITY_TICKS): Boolean {
    val duration = resistedFreezeTicks(ticks, freezeResistance)
    if (duration <= 0) return false
    val now = currentMapClock
    if (isFrozen() || now < freezeImmuneUntil) return false
    frozenUntil = now + duration
    freezeImmuneUntil = frozenUntil + immunityTicks
    return true
}

/** Whether the npc is frozen right now. */
public fun Npc.isFrozen(): Boolean = currentMapClock < frozenUntil

/** Ticks of freeze left (0 when free). */
public fun Npc.freezeTicksLeft(): Int = if (isFrozen()) frozenUntil - currentMapClock else 0

/**
 * Ends a freeze now and returns the ticks it removed (0 when not frozen). The immunity still
 * follows, as when the freeze runs out (immunity after an unbind is unsourced).
 */
public fun Npc.unfreeze(): Int {
    val left = freezeTicksLeft()
    if (left <= 0) return 0
    val now = currentMapClock
    val immunity = freezeImmuneUntil - frozenUntil
    frozenUntil = now
    freezeImmuneUntil = now + maxOf(0, immunity)
    return left
}

/**
 * Stun (OSRS Wiki "Stun (status)"): the npc can neither move nor attack for [ticks]. Stuns do not
 * stack (Wiki, Shove): returns false when the npc is already stunned.
 */
public fun Npc.stun(ticks: Int): Boolean {
    if (ticks <= 0 || isStunned()) return false
    stunnedUntil = currentMapClock + ticks
    return true
}

/** Whether the npc is stunned right now. */
public fun Npc.isStunned(): Boolean = currentMapClock < stunnedUntil

/** Whether regular movement is refused this tick (frozen or stunned). */
public fun Npc.isMovementBlocked(): Boolean = isFrozen() || isStunned()

/** The npc type's freeze resistance in percent (Wiki; 0 when not set). */
public val Npc.freezeResistance: Int
    get() = visType.param(params.freeze_resistance)

/** [ticks] shortened by [resistancePercent], rounded down (rounding unsourced); 0 when immune. */
public fun resistedFreezeTicks(ticks: Int, resistancePercent: Int): Int {
    if (ticks <= 0 || resistancePercent >= 100) return 0
    val resist = resistancePercent.coerceAtLeast(0)
    return ticks * (100 - resist) / 100
}

public const val NPC_FREEZE_IMMUNITY_TICKS: Int = 5
