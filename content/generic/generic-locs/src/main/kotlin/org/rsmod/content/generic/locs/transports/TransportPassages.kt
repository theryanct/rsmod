package org.rsmod.content.generic.locs.transports

import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid

/**
 * A [TransportPassages] hook's refusal: true to refuse the player, who then stays where they are. It may play a
 * dialogue first (a door's keeper telling them why); the passage only starts after it returns false, so a chat closed
 * early, a walk away or a logout while it runs never lets the player through. A row whose hook has none runs exactly
 * as without it.
 */
public typealias Refuse = suspend ProtectedAccess.() -> Boolean

/**
 * Hooks on single loc transport rows, for content that must know a player went through one (a quest stage that moves
 * when the player passes a door). generic-locs can't see quest state, so content registers here at startup, as
 * [TransportQuests] does. Opt-in per loc id and row origin: a row nobody registered runs exactly as without this.
 *
 * A hook never changes the row or its target. [Before] can only refuse, with a line shown to the player, before the
 * passage starts; [Refuse] can only refuse too, after [Before], and may play a dialogue while it decides; [Arrived]
 * runs once, after the move, only when the player stands on the row's target tile.
 */
public object TransportPassages {
    /** A refusal line for this player, or null to let them through. */
    public fun interface Before {
        public fun refusal(player: Player): String?
    }

    /** The player went through and stands on the row's target tile. */
    public fun interface Arrived {
        public fun arrived(player: Player)
    }

    internal class Hook(val owner: String, val before: Before?, val arrived: Arrived?, val refuse: Refuse? = null)

    private val hooks = HashMap<Pair<Int, CoordGrid>, Hook>()

    /**
     * Registers [owner]'s hook on the row of loc [locId] whose origin is exactly [origin]. Refuses (throws, so boot
     * stops) when no such row exists, or when another owner already hooked that row. The same owner registering again
     * (a second boot in one process) replaces its own hook.
     */
    public fun register(
        owner: String,
        locId: Int,
        origin: CoordGrid,
        before: Before? = null,
        arrived: Arrived? = null,
        refuse: Refuse? = null,
    ) {
        require(before != null || arrived != null || refuse != null) {
            "Transport passage hook on loc $locId at $origin has nothing to run."
        }
        require(LocTransports.hasOrigin(locId, origin)) { "Transport passage hook on loc $locId at $origin: no such row." }
        val key = locId to origin
        val held = hooks[key]
        require(held == null || held.owner == owner) {
            "Two transport passage hooks on loc $locId at $origin: ${held?.owner} and $owner."
        }
        hooks[key] = Hook(owner, before, arrived, refuse)
    }

    /** Takes [owner]'s own hook off that row again (a test's clean-up); another owner's hook stays. */
    public fun unregister(owner: String, locId: Int, origin: CoordGrid) {
        val key = locId to origin
        if (hooks[key]?.owner == owner) hooks.remove(key)
    }

    internal fun hookFor(locIds: Collection<Int>, origin: CoordGrid): Hook? =
        locIds.firstNotNullOfOrNull { hooks[it to origin] }
}
