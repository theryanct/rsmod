package org.rsmod.api.player.features

import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.WeakHashMap
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player

/**
 * Every follower npc a player has out (pets, kittens/cats, dogs, quest companions, Mudfoot,
 * thralls), so engine-level features such as the equipment tab's "Call follower" button can find
 * them without depending on the content modules that own them. Each owner [register]s the npc
 * when it spawns it and [unregister]s it when it removes it.
 *
 * A player can have more than one (e.g. a pet and a thrall); [followers] lists them oldest first.
 * An entry whose npc has left the world (lifetime ran out, plane/instance change) is kept when its
 * owner gave a respawn, which [respawn] uses to bring it back, and dropped otherwise.
 */
@Singleton
public class FollowerRegistry @Inject constructor() {
    public class Entry internal constructor(public val npc: Npc, internal val respawn: ((Player) -> Npc?)?) {
        public val inWorld: Boolean
            get() = npc.isSlotAssigned

        public val canRespawn: Boolean
            get() = respawn != null
    }

    private val entries = WeakHashMap<Player, MutableList<Entry>>()

    /**
     * @param respawn spawns [player]'s follower again (registering the new npc) after [npc] left
     *   the world, or returns null when it can't come back; null for followers that never return.
     */
    @Synchronized
    public fun register(player: Player, npc: Npc, respawn: ((Player) -> Npc?)? = null) {
        val list = entries.getOrPut(player) { mutableListOf() }
        list.removeAll { it.npc === npc }
        list += Entry(npc, respawn)
    }

    /** Removes [npc] only (another follower of [player] stays registered). */
    @Synchronized
    public fun unregister(player: Player, npc: Npc) {
        val list = entries[player] ?: return
        list.removeAll { it.npc === npc }
        if (list.isEmpty()) entries.remove(player)
    }

    /** [player]'s followers, oldest first; npcs gone from the world with no respawn are dropped. */
    @Synchronized
    public fun followers(player: Player): List<Entry> {
        val list = entries[player] ?: return emptyList()
        list.removeAll { !it.inWorld && it.respawn == null }
        if (list.isEmpty()) entries.remove(player)
        return list.toList()
    }

    /** The most recently registered follower still out, if any. */
    public fun current(player: Player): Npc? = followers(player).lastOrNull { it.inWorld }?.npc

    /**
     * Brings back [entry]'s npc through its owner (which re-registers the new npc). The old entry
     * is dropped either way; returns the new npc or null.
     */
    public fun respawn(player: Player, entry: Entry): Npc? {
        unregister(player, entry.npc)
        return entry.respawn?.invoke(player)
    }
}
