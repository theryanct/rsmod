package org.rsmod.api.death

import java.util.concurrent.ConcurrentHashMap
import org.rsmod.game.entity.Npc

/**
 * How long an npc's death takes, for a death seq with no frame data in the cache (its tick duration is 0, and
 * [StandardNpcAccess.delay][org.rsmod.api.npc.access.StandardNpcAccess.delay] refuses it, so the npc never died).
 * Opt-in by npc name: the boss toolkit fills it from a spec's `[npc] death_ticks`; an npc without a row keeps its seq's
 * own length.
 */
public object NpcDeathTicks {
    private val byName = ConcurrentHashMap<String, Int>()

    public fun register(npcName: String, ticks: Int) {
        require(ticks > 0) { "death ticks of $npcName must be above 0: $ticks" }
        byName[npcName] = ticks
    }

    public fun clear() {
        byName.clear()
    }

    public fun of(npc: Npc): Int? {
        val name = npc.type.internalName ?: return null
        return byName[name]
    }

    /** Every npc name with a row (tests: nothing leaks to npcs whose spec doesn't ask). */
    public fun names(): Set<String> = byName.keys.toSet()
}
