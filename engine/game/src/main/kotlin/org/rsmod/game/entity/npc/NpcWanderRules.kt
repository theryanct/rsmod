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

    /** Per-type wander range overrides (index = type id, -1 = none); copy-on-write for readers. */
    @Volatile private var ranges: IntArray = IntArray(0)

    /**
     * Overrides [typeId]'s cache wander range at runtime (the OSRS Wiki import in world-spawns),
     * for the same identity-hash reason as [holdInPlace]. Unlike [holdInPlace], a range of 0 is the
     * normal "stand still" mode: a displaced npc walks back to its spawn tile.
     */
    @Synchronized
    public fun setWanderRange(typeId: Int, range: Int) {
        require(typeId >= 0 && range >= 0) { "Invalid wander override: type=$typeId, range=$range" }
        val copy = ranges.copyOf(maxOf(ranges.size, typeId + 1))
        for (i in ranges.size until copy.size) copy[i] = NONE
        copy[typeId] = range
        ranges = copy
    }

    /** The override for [typeId], or [default] (the cache wander range) if none is set. */
    public fun wanderRange(typeId: Int, default: Int): Int {
        val current = ranges
        if (typeId < 0 || typeId >= current.size) return default
        val range = current[typeId]
        return if (range == NONE) default else range
    }

    private const val NONE = -1
}
