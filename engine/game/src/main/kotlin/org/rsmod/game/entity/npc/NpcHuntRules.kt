package org.rsmod.game.entity.npc

import org.rsmod.game.entity.Player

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

    /**
     * Hunt vetoes: content that makes an npc type ignore some players (God Wars Dungeon followers
     * leave alone a player wearing an item of their god). Checked per player by the hunt; `true` =
     * this npc type does not pick that player.
     */
    public fun interface HuntVeto {
        public fun skip(npcTypeId: Int, player: Player): Boolean
    }

    @Volatile private var vetoes: List<HuntVeto> = emptyList()

    @Synchronized
    public fun addVeto(veto: HuntVeto) {
        vetoes = vetoes + veto
    }

    @Synchronized
    public fun removeVeto(veto: HuntVeto) {
        vetoes = vetoes - veto
    }

    /** `true` if any registered veto says npc type [typeId] leaves [player] alone. */
    public fun vetoed(typeId: Int, player: Player): Boolean {
        val current = vetoes
        for (i in current.indices) if (current[i].skip(typeId, player)) return true
        return false
    }

    private fun IntArray.with(index: Int, value: Int): IntArray {
        val copy = copyOf(maxOf(size, index + 1))
        for (i in size until copy.size) copy[i] = NONE
        copy[index] = value
        return copy
    }

    private const val NONE = -1
}
