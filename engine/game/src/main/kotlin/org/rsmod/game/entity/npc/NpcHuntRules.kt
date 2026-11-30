package org.rsmod.game.entity.npc

/**
 * Per-type hunt mode / hunt range overrides set at runtime (the OSRS Wiki aggression import in
 * world-spawns). The OpenRS2 cache is the client cache, which has no server-only hunt opcodes, so
 * without these every npc loads with `huntMode = null` and never attacks players on sight.
 *
 * A runtime table instead of a cache edit: editing ~2000 npc types would change their identity
 * hashes and break every hashed `find(name, hash)` reference (same reason as [NpcWanderRules]).
 */
public object NpcHuntRules {
    /** Index = npc type id; [NONE] = no override. Copy-on-write for lock-free readers. */
    @Volatile private var modes: IntArray = IntArray(0)
    @Volatile private var ranges: IntArray = IntArray(0)

    @Synchronized
    public fun setHunt(typeId: Int, mode: Int, range: Int) {
        require(typeId >= 0 && mode >= 0 && range >= 0) {
            "Invalid hunt override: type=$typeId, mode=$mode, range=$range"
        }
        modes = modes.with(typeId, mode)
        ranges = ranges.with(typeId, range)
    }

    /** Drops the override for [typeId] (tests that set one restore the cache hunt). */
    @Synchronized
    public fun clearHunt(typeId: Int) {
        if (typeId < 0 || typeId >= modes.size) return
        modes = modes.with(typeId, NONE)
        ranges = ranges.with(typeId, NONE)
    }

    /** The override for [typeId], or [default] (the cache hunt mode) if none is set. */
    public fun huntMode(typeId: Int, default: Int?): Int? {
        val current = modes
        if (typeId < 0 || typeId >= current.size) return default
        val mode = current[typeId]
        return if (mode == NONE) default else mode
    }

    /** The override for [typeId], or [default] (the cache hunt range) if none is set. */
    public fun huntRange(typeId: Int, default: Int): Int {
        val current = ranges
        if (typeId < 0 || typeId >= current.size) return default
        val range = current[typeId]
        return if (range == NONE) default else range
    }

    private fun IntArray.with(index: Int, value: Int): IntArray {
        val copy = copyOf(maxOf(size, index + 1))
        for (i in size until copy.size) copy[i] = NONE
        copy[index] = value
        return copy
    }

    private const val NONE = -1
}
