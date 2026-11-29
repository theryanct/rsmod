package org.rsmod.game.entity.npc

import java.util.concurrent.ConcurrentHashMap

/**
 * Npc types that must never random-walk, whatever their cache wander range says (fishing spots:
 * the cache gives them a wander range, so the generic wander mode walked them onto land). Content
 * registers type ids at startup; the wander mode then holds such npcs on their spawn tile.
 *
 * A runtime set instead of a cache edit: editing the npc types would change their identity hashes
 * and break every hashed `find(name, hash)` reference to them.
 */
public object NpcWanderRules {
    private val stationary: MutableSet<Int> = ConcurrentHashMap.newKeySet()

    public fun holdInPlace(typeId: Int) {
        stationary += typeId
    }

    public fun isStationary(typeId: Int): Boolean = typeId in stationary
}
