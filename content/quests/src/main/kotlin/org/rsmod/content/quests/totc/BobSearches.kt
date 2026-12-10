package org.rsmod.content.quests.totc

import java.util.concurrent.ConcurrentHashMap
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid

/**
 * Other quests' searches for Bob the cat: Dragon Slayer II (ds2 90-95) has the player find him
 * again with the catspeak amulet (e)'s whisker compass. A Tail of Two Cats owns Bob's spawn and the
 * compass; a search registered here puts him at its spot when that quest has none of its own.
 */
public object BobSearches {
    // transient: startup registrations (each boot re-registers); no per-player state.
    private val searches = ConcurrentHashMap<String, (Player) -> CoordGrid?>()

    // transient: A Tail of Two Cats' spawn hook, set at its startup.
    @Volatile internal var spawner: ((Player) -> Unit)? = null

    /** [owner] names the quest; [search] gives the player's Bob spot, or null when not searching. */
    public fun register(owner: String, search: (Player) -> CoordGrid?) {
        searches[owner] = search
    }

    internal fun spot(player: Player): CoordGrid? = searches.values.firstNotNullOfOrNull { it(player) }

    /** A quest's state change started a search: Bob moves to the player's spot (or leaves). */
    public fun refresh(player: Player) {
        spawner?.invoke(player)
    }
}
