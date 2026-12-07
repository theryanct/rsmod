package org.rsmod.api.npc.interact

import java.util.Collections
import java.util.WeakHashMap
import org.rsmod.game.entity.Npc

/**
 * Per-npc ap range overrides for ranged/magic attackers. The npc's player mode rebuilds its ap
 * interaction every tick from its attack range ([AiPlayerInteractions.interactAp]), so a hybrid
 * chooser that wants the npc to walk in (Obor under Protect from Missiles) sets the reach here and
 * it holds until changed. `null` (or [clear]) = the npc type's attack range.
 */
public object NpcApRanges {
    private val ranges: MutableMap<Npc, Int> = Collections.synchronizedMap(WeakHashMap())

    public operator fun get(npc: Npc): Int? = ranges[npc]

    public operator fun set(npc: Npc, range: Int) {
        ranges[npc] = range
    }

    public fun clear(npc: Npc) {
        ranges.remove(npc)
    }
}
