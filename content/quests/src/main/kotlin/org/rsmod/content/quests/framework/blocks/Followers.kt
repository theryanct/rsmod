package org.rsmod.content.quests.framework.blocks

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.player.features.FollowerRegistry
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.type.npc.NpcType
import org.rsmod.map.CoordGrid

/**
 * QUEST BLOCK 1: quest followers (an npc that follows the player through part of a quest: a
 * stray dog, a tail, an escort). Reviewed by world.
 *
 * Bug class: followers that vanished mid-sequence, were spawned twice, survived logout, or broke
 * "Call follower" / the client's "your follower" ops. Built on [TempSpawns] (one per player uid and
 * key, idempotent, owner logout despawns it) and the engine's [FollowerRegistry] (Call follower,
 * respawn next to the player after a teleport or plane change, varp `follower_npc`):
 * - [start] is idempotent; the lifetime is effectively unlimited, so it never despawns mid-sequence;
 *   only [stop] (idempotent), the owner's logout, or a quest stage change you handle ends it;
 * - a follower that left the world (teleport, plane) comes back next to the player through the
 *   registry's respawn;
 * - [has] answers the transcripts' "If the player currently has a follower:" conditions.
 *
 * Inject it (one per injector: no static state).
 */
@Singleton
public class Followers
@Inject
constructor(private val spawns: TempSpawns, private val registry: FollowerRegistry) {
    /** [player]'s follower under [key], spawned at [at] if not out already. */
    public fun start(player: Player, key: String, type: NpcType, at: CoordGrid = player.coords): Npc {
        spawns.active(player, key)?.let { return it }
        val npc = spawns.spawn(player, key, type, at, LIFETIME)
        npc.resetMovement()
        npc.mode = NpcMode.PlayerFollow
        npc.facePlayer(player)
        registry.register(player, npc) { owner -> respawn(owner, key, type) }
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

    /** Left the world (teleport, plane change): the same follower next to the player. */
    private fun respawn(player: Player, key: String, type: NpcType): Npc? {
        val old = spawns.active(player, key)
        if (old != null) return null
        return start(player, key, type, player.coords)
    }

    private companion object {
        const val LIFETIME = Int.MAX_VALUE - 1
    }
}
