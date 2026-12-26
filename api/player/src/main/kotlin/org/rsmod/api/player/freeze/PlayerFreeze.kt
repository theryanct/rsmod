package org.rsmod.api.player.freeze

import kotlin.math.abs
import kotlin.math.max
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid

/**
 * Freeze (OSRS Wiki "Freeze"; also bind / entangle / root): the player cannot walk or run for
 * [ticks], then is immune to freezes for [immunityTicks] (5 for ice spells, curse spells and
 * most sources). Only regular movement stops: teleports, forced movement and adjacent loc
 * interactions (ladders) still work, and the player can still attack, eat and cast.
 *
 * The freeze ends early when its [source] dies or leaves, or is more than [range] tiles away
 * (x/z only, as on the Wiki: a plane change does not break it). The Wiki gives 10 tiles for
 * player sources (max weapon range); npc sources default to 12. Immunity starts when it ends.
 *
 * Returns false (nothing happens) when the player is already frozen or still immune.
 */
public fun Player.freeze(
    ticks: Int,
    source: PathingEntity? = null,
    immunityTicks: Int = FREEZE_IMMUNITY_TICKS,
    range: Int = if (source is Player) PLAYER_SOURCE_RANGE else NPC_SOURCE_RANGE,
): Boolean {
    if (ticks <= 0) return false
    val now = currentMapClock
    if (isFrozen() || now < freezeImmuneUntil) return false
    frozenUntil = now + ticks
    freezeImmuneUntil = frozenUntil + immunityTicks
    freezeSource = source
    freezeRange = range
    return true
}

/**
 * Whether the player is frozen right now. Ends the freeze (starting the immunity) if its source
 * died, despawned or is out of range.
 */
public fun Player.isFrozen(): Boolean {
    val now = currentMapClock
    if (now >= frozenUntil) return false
    val source = freezeSource ?: return true
    if (sourceGone(source) || outOfRange(source)) {
        endFreeze(now)
        return false
    }
    return true
}

/** Ticks of freeze left (0 when free). */
public fun Player.freezeTicksLeft(): Int = if (isFrozen()) frozenUntil - currentMapClock else 0

/** Ends a freeze now (immunity still follows); e.g. on death. Clears immunity if [clearImmunity]. */
public fun Player.unfreeze(clearImmunity: Boolean = false) {
    val now = currentMapClock
    if (now < frozenUntil) endFreeze(now)
    if (clearImmunity) freezeImmuneUntil = -1
}

private fun Player.endFreeze(now: Int) {
    val immunity = freezeImmuneUntil - frozenUntil
    frozenUntil = now
    freezeImmuneUntil = now + max(0, immunity)
    freezeSource = null
}

private fun sourceGone(source: PathingEntity): Boolean =
    !source.isSlotAssigned || (source is Npc && source.hitpoints <= 0)

private fun Player.outOfRange(source: PathingEntity): Boolean {
    val dx = abs(source.coords.x - coords.x)
    val dz = abs(source.coords.z - coords.z)
    return max(dx, dz) > freezeRange
}

/**
 * Stun (OSRS Wiki "Stun (status)": "Stuns disable a player's ability to perform several game actions such as attacking
 * and moving"): marks the player stunned for [ticks], as [Npc] stuns are. The caller also stops the walk (a freeze) and
 * the attacks (the action delay); this is what tells a stun from a bind, e.g. to Auto Retaliate. Stuns do not stack
 * (Wiki, Shove): returns false when the player is already stunned.
 */
public fun Player.stun(ticks: Int): Boolean {
    if (ticks <= 0 || isStunned()) return false
    stunnedUntil = currentMapClock + ticks
    return true
}

/** Whether the player is stunned right now. */
public fun Player.isStunned(): Boolean = currentMapClock < stunnedUntil

/** Ends a stun now (e.g. on death). */
public fun Player.unstun() {
    stunnedUntil = -1
}

/**
 * The tile a frozen player last clicked to walk to, and the map clock of the click: their walk is refused
 * (PlayerMovementProcessor), but where they clicked is the way they face (the Eclipse Moon's Clones: "You must face
 * your character toward each clone ... If you click multiple times, only the last click matters", Wiki "Moons of
 * Peril/Strategies"). Kept weakly by player: a logged-out player leaves nothing behind.
 */
public object FrozenClicks {
    private val clicks = java.util.WeakHashMap<Player, Pair<CoordGrid, Int>>()

    /** [player] clicked toward [at] while frozen. */
    public fun record(player: Player, at: CoordGrid) {
        clicks[player] = at to player.currentMapClock
    }

    /** [player]'s last click while frozen and its clock, or null. */
    public fun last(player: Player): Pair<CoordGrid, Int>? = clicks[player]

    public fun clear(player: Player) {
        clicks.remove(player)
    }
}

public const val FREEZE_IMMUNITY_TICKS: Int = 5
public const val PLAYER_SOURCE_RANGE: Int = 10
public const val NPC_SOURCE_RANGE: Int = 12
public const val FROZEN_MESSAGE: String = "A magical force stops you from moving."
