package org.rsmod.content.bosses.toolkit

import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList

/**
 * The God Wars generals' room-wide attacks (DRAFTS.md `aoe_room`): every player inside a boss's
 * arena box. Graardor's slam now; Zilyana, K'ril and Kree'arra reuse it.
 */
public object BossRoom {
    /** Players inside boss spec [key]'s arena (empty when the spec is not loaded). */
    public fun players(key: String, players: PlayerList): List<Player> {
        val spec = BossArenas.specs.firstOrNull { it.key == key } ?: return emptyList()
        return players.filter { spec.contains(it.coords) }
    }
}
