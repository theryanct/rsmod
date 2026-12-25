package org.rsmod.api.death

import java.util.concurrent.ConcurrentHashMap
import org.rsmod.game.entity.Npc

/**
 * How long a dead npc stays gone before it respawns, in place of its type's respawn rate (the engine default of 100
 * ticks when the cache and npcs.toml give none). Opt-in by npc name: the boss toolkit fills it from a spec's
 * `[npc] respawn_ticks` when above 0; an npc without a row keeps its type's rate.
 */
public object NpcRespawnTicks {
    private val byName = ConcurrentHashMap<String, Int>()

    public fun register(npcName: String, ticks: Int) {
        require(ticks > 0) { "respawn ticks of $npcName must be above 0: $ticks" }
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
