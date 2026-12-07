package org.rsmod.api.death

import java.util.concurrent.CopyOnWriteArrayList
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player

/**
 * How many times an npc's drop table is rolled for a kill: 1, unless a registered source says more
 * (the boss drop multiplier in content/bosses, default 1x). The highest answer wins.
 */
public object NpcDropRolls {
    private val sources = CopyOnWriteArrayList<(Npc, Player) -> Int>()

    /** Register from a plugin's `startup()`. */
    public fun register(source: (npc: Npc, hero: Player) -> Int) {
        sources += source
    }

    public fun rollsFor(npc: Npc, hero: Player): Int =
        sources.maxOfOrNull { it(npc, hero) }?.coerceAtLeast(1) ?: 1
}

/**
 * Whether a kill of [Npc] earns its boss rewards (drop table, kill count, boss pet). True unless a
 * registered filter says no: content/bosses answers false for a boss npc type its arena did not
 * spawn (Ides of Milk's quest bull is the same npc as Brutus, but keeps its quest fight and drops).
 */
public object BossRewards {
    private val filters = CopyOnWriteArrayList<(Npc) -> Boolean>()

    /** Register from a plugin's `startup()`. */
    public fun register(filter: (npc: Npc) -> Boolean) {
        filters += filter
    }

    public fun eligible(npc: Npc): Boolean = filters.all { it(npc) }
}
