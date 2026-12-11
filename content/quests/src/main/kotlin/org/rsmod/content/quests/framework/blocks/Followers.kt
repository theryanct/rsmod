package org.rsmod.content.quests.framework.blocks

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.player.features.FollowerRegistry
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.type.npc.NpcType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * QUEST BLOCK 1: quest followers (an npc that follows the player through part of a quest: a
 * stray dog, a tail, an escort). Reviewed by world.
 *
 * Bug class: followers that vanished mid-sequence, were spawned twice, survived logout, or broke
 * "Call follower" / the client's "your follower" ops. Built on [TempSpawns] (one per player uid and
 * key, idempotent, owner logout despawns it) and the engine's [FollowerRegistry] (Call follower,
 * respawn next to the player after a teleport or plane change, varp `follower_npc`):
 * - [start] is idempotent; the lifetime is effectively unlimited, so it never despawns
 *   mid-sequence; only [stop] (idempotent), the owner's logout, or a quest stage change you
 *   handle ends it;
 * - a follower that left the world (teleport, plane) comes back next to the player through the
 *   registry's respawn;
 * - [has] (any follower: pet, cat or quest) answers the transcripts' "If the player currently has
 *   a follower:" conditions; [has] with a key is only this quest's follower;
 * - followers that persist across logins ([persist], world's Mudfoot case): the owner's logout puts
 *   it away (TempSpawns + FollowerRegistry both clear), and [FollowersScript] re-creates it for the
 *   NEW player object on login while the quest still `wanted`s it, re-registers and resyncs.
 *
 * Inject it (one per injector: no static state).
 */
@Singleton
public class Followers
@Inject
constructor(private val spawns: TempSpawns, private val registry: FollowerRegistry) {
    private class Persist(val type: NpcType, val drivesVarp: Boolean?, val wanted: (Player) -> Boolean)

    private val persistent = java.util.concurrent.ConcurrentHashMap<String, Persist>()

    /**
     * Declares [key] a follower that comes back after a relog while [wanted] holds (e.g. the
     * quest stage still has it with you). Call from the quest's startup(); [start] it as usual.
     */
    public fun persist(
        key: String,
        type: NpcType,
        drivesVarp: Boolean? = null,
        wanted: (Player) -> Boolean,
    ) {
        persistent[key] = Persist(type, drivesVarp, wanted)
    }

    /** The keys quests declared with [persist] (the playthrough runner checks [FollowersScript] is loaded). */
    public val persistedKeys: Set<String>
        get() = persistent.keys.toSet()

    /** Login: bring back every persistent follower [player] should have (new player object). */
    internal fun restore(player: Player) {
        var any = false
        for ((key, p) in persistent) {
            if (!p.wanted(player)) continue
            start(player, key, p.type, player.coords, p.drivesVarp)
            any = true
        }
        if (any) registry.resync(player)
    }

    /** [player]'s follower under [key], spawned at [at] if not out already. */
    public fun start(
        player: Player,
        key: String,
        type: NpcType,
        at: CoordGrid = player.coords,
        drivesVarp: Boolean? = null,
    ): Npc {
        spawns.active(player, key)?.let { return it }
        val npc = spawns.spawn(player, key, type, at, LIFETIME)
        npc.resetMovement()
        npc.mode = NpcMode.PlayerFollow
        npc.facePlayer(player)
        registry.register(player, npc, drivesVarp ?: npc.type.follower) { owner -> respawn(owner, key, type, drivesVarp) }
        return npc
    }

    /** Puts [player]'s follower under [key] away (idempotent). */
    public fun stop(player: Player, key: String) {
        val npc = spawns.active(player, key) ?: return
        registry.unregister(player, npc)
        spawns.despawn(player, key)
    }

    public fun active(player: Player, key: String): Npc? = spawns.active(player, key)

    /** Any follower out (quest, pet, cat): the transcripts' "currently has a follower" check. */
    public fun has(player: Player): Boolean = registry.current(player) != null

    /** This quest's follower under [key] is out (a pet or another quest's doesn't count). */
    public fun has(player: Player, key: String): Boolean = spawns.active(player, key) != null

    /** Left the world (teleport, plane change): the same follower next to the player. */
    private fun respawn(player: Player, key: String, type: NpcType, drivesVarp: Boolean?): Npc? {
        val old = spawns.active(player, key)
        if (old != null) return null
        return start(player, key, type, player.coords, drivesVarp)
    }

    private companion object {
        const val LIFETIME = Int.MAX_VALUE - 1
    }
}

/** Re-creates persistent quest followers at login ([Followers.persist]). */
public class FollowersScript @Inject constructor(private val followers: Followers) :
    PluginScript() {
    override fun ScriptContext.startup() {
        onPlayerLogin { followers.restore(player) }
    }
}
