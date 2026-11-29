package org.rsmod.game.entity.npc

import java.util.concurrent.ConcurrentHashMap

/**
 * Npc types the player interacts with across a barrier: behind a shop counter or hut rail, through
 * cell bars (blockwalk, not blockrange), so no tile beside them is reachable by walking. For such a
 * type, every op (except Attack) runs its normal op handler once the player is within the
 * registered range with line of sight, as OSRS does: Talk-to, Trade, Buy-*, Pay, Collect... all at
 * once, without an ap binding per op (PlayerInteractionProcessor, NpcInteractions.barrierRange).
 *
 * Content registers type ids at startup (the quests framework's `npc_barriers.tsv` and
 * QuestTalk.overBarrier). A runtime map instead of a cache edit: editing the npc types would
 * change their identity hashes and break every hashed `find(name, hash)` reference to them.
 */
public object NpcBarrierRules {
    private val ranges: MutableMap<Int, Int> = ConcurrentHashMap()

    /** Lets every op on [typeId] run from up to [range] tiles with line of sight. */
    public fun interactAcross(typeId: Int, range: Int) {
        require(typeId >= 0 && range > 0) { "Invalid barrier rule: type=$typeId, range=$range" }
        ranges.merge(typeId, range, ::maxOf)
    }

    /** The across-barrier range for [typeId], or 0 when it has none. */
    public fun range(typeId: Int): Int = ranges[typeId] ?: 0

    /** Drops [typeId]'s rule (tests that flag a factory type). */
    public fun remove(typeId: Int) {
        ranges.remove(typeId)
    }

    /** The registered type ids (for the reach sweep). */
    public fun typeIds(): Set<Int> = ranges.keys.toSet()
}
