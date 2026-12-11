package org.rsmod.api.player.features

import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.WeakHashMap
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.varp.VarpType

/**
 * Every follower npc a player has out (pets, kittens/cats, dogs, quest companions, Mudfoot,
 * thralls), so engine-level features such as the equipment tab's "Call follower" button can find
 * them without depending on the content modules that own them. Each owner [register]s the npc
 * when it spawns it and [unregister]s it when it removes it.
 *
 * A player can have more than one (e.g. a pet and a thrall); [followers] lists them oldest first.
 * An entry whose npc has left the world (despawned, lifetime ran out, plane/instance change) is
 * kept only when its owner gave a respawn, which [respawn] uses to bring it back; every accessor
 * drops the others ([Entry.isStale]). Owners unregister on put-away / logout; [clear] also runs
 * at logout (EquipmentTabScript) so nothing outlives the session.
 *
 * It also keeps varp `follower_npc` (447) on the player's newest follower that the cache flags as
 * one (pets, cats, dogs) or whose owner opts in ([register] drivesVarp), -1 for none: the client
 * treats every other follower as someone else's and moves its ops below "Walk here" (a cat's
 * left-click Pick-up became a walk). OSRS packs it as npc type << 16 | slot ([packed]): Quest
 * Helper reads the type from the high bits (A Ruff Situation's "stray dog following you").
 */
@Singleton
public class FollowerRegistry @Inject constructor() {
    public class Entry
    internal constructor(
        public val npc: Npc,
        internal val respawn: ((Player) -> Npc?)?,
        internal val drivesVarp: Boolean,
    ) {
        public val inWorld: Boolean
            get() = npc.isSlotAssigned

        public val canRespawn: Boolean
            get() = respawn != null

        /** Gone from the world (despawned, lifetime ran out) with no way back: dropped. */
        internal val isStale: Boolean
            get() = !inWorld && respawn == null
    }

    private val entries = WeakHashMap<Player, MutableList<Entry>>()

    /**
     * @param respawn spawns [player]'s follower again (registering the new npc) after [npc] left
     *   the world, or returns null when it can't come back; null for followers that never return.
     * @param drivesVarp whether [npc] can be `follower_npc`: the cache's follower flag by default;
     *   quest followers whose type lacks it but that OSRS still reports there (A Ruff Situation's
     *   stray dog, which Quest Helper reads from the varp) pass true.
     */
    @Synchronized
    public fun register(
        player: Player,
        npc: Npc,
        drivesVarp: Boolean = npc.type.follower,
        respawn: ((Player) -> Npc?)? = null,
    ) {
        val list = entries.getOrPut(player) { mutableListOf() }
        list.removeAll { it.npc === npc || it.isStale }
        list += Entry(npc, respawn, drivesVarp)
        syncVarp(player, list)
    }

    /** Drops every follower of [player] (logout: each owner puts its npc away too). */
    @Synchronized
    public fun clear(player: Player) {
        entries.remove(player)
        syncVarp(player, null)
    }

    /** Removes [npc] only (another follower of [player] stays registered). */
    @Synchronized
    public fun unregister(player: Player, npc: Npc) {
        val list = entries[player] ?: return
        list.removeAll { it.npc === npc }
        if (list.isEmpty()) entries.remove(player)
        syncVarp(player, list)
    }

    /** [player]'s followers, oldest first; npcs gone from the world with no respawn are dropped. */
    @Synchronized
    public fun followers(player: Player): List<Entry> {
        val list = entries[player] ?: return emptyList()
        if (list.removeAll { it.isStale }) syncVarp(player, list)
        if (list.isEmpty()) entries.remove(player)
        return list.toList()
    }

    /** The most recently registered follower still in the world, if any. */
    public fun current(player: Player): Npc? = followers(player).lastOrNull { it.inWorld }?.npc

    /**
     * Brings back [entry]'s npc through its owner (which re-registers the new npc). The old entry
     * is dropped either way; returns the new npc or null.
     */
    public fun respawn(player: Player, entry: Entry): Npc? {
        // Back in the world meanwhile (or never left): nothing to respawn.
        if (entry.inWorld) return entry.npc
        unregister(player, entry.npc)
        val npc = entry.respawn?.invoke(player) ?: return null
        // A respawn that didn't land in the world is no follower.
        if (!npc.isSlotAssigned) {
            unregister(player, npc)
            return null
        }
        return npc
    }

    /**
     * Sets varp `follower_npc` from what is registered now (login: it is never saved, see
     * VarpSaveRules; owners that restore a follower at login set it again by registering).
     */
    @Synchronized
    public fun resync(player: Player) {
        syncVarp(player, entries[player])
    }

    private fun syncVarp(player: Player, list: List<Entry>?) {
        val npc = list?.lastOrNull { it.inWorld && it.drivesVarp }?.npc
        // OSRS packs the follower's npc type in the high 16 bits and its slot in the low 16 (Quest
        // Helper reads `follower_npc >> 16` for "the stray dog is following you", A Ruff Situation).
        val value = npc?.let { packed(it) } ?: NO_FOLLOWER
        if (player.vars[FollowerVarps.follower_npc] != value) {
            VarPlayerIntMapSetter.set(player, FollowerVarps.follower_npc, value)
        }
    }

    public companion object {
        public const val NO_FOLLOWER: Int = -1

        /** The `follower_npc` value for [npc]: type id << 16 | slot. */
        public fun packed(npc: Npc): Int = (npc.type.id shl 16) or (npc.slotId and 0xFFFF)
    }
}

public object FollowerVarps : VarpReferences() {
    /** The player's own follower npc's slot (the client's "your follower"), -1 for none. */
    public val follower_npc: VarpType = find("follower_npc")
}
