package org.rsmod.api.death

import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hook.StartupHooks

/**
 * How many times an npc's drop table is rolled for a kill: 1, unless a registered source says more
 * (the boss drop multiplier in content/bosses, default 1x). The highest answer wins.
 */
public object NpcDropRolls {
    private val sources = StartupHooks<(Npc, Player) -> Int>()

    /** Register from a plugin's `startup()`. */
    public fun register(source: (npc: Npc, hero: Player) -> Int) {
        sources += source
    }

    public fun rollsFor(npc: Npc, hero: Player): Int =
        sources.maxOfOrNull { it(npc, hero) }?.coerceAtLeast(1) ?: 1
}

/**
 * Npcs whose drops must land where the killer can walk to them: when the death tile has no route
 * from the hero's tile, the drop goes under the hero instead (Authored, not Wiki: OSRS bosses drop
 * under themselves, but ours can die past a fence their instance doesn't have; Ryan 12-06, Brutus
 * behind his pen gate). content/bosses registers its arena bosses.
 */
public object NpcDropReach {
    private val filters = StartupHooks<(Npc) -> Boolean>()

    /** Register from a plugin's `startup()`. */
    public fun register(filter: (npc: Npc) -> Boolean) {
        filters += filter
    }

    public fun required(npc: Npc): Boolean = filters.any { it(npc) }
}

/**
 * Whether a kill of [Npc] earns its boss rewards (drop table, kill count, boss pet). True unless a
 * registered filter says no: content/bosses answers false for a boss npc type its arena did not
 * spawn (Ides of Milk's quest bull is the same npc as Brutus, but keeps its quest fight and drops).
 */
public object BossRewards {
    private val filters = StartupHooks<(Npc) -> Boolean>()

    /** Register from a plugin's `startup()`. */
    public fun register(filter: (npc: Npc) -> Boolean) {
        filters += filter
    }

    public fun eligible(npc: Npc): Boolean = filters.all { it(npc) }
}

/**
 * Whether a kill of [Npc] counts in the kill count of its name (the collection log's). True unless a registered filter
 * says no: a quest's form that shares a boss's name but is not his fight (Dragon Slayer II's Vorkath, "Vorkath" too)
 * keeps its drops and stays out of his count, which his 50th-kill head reads.
 */
public object KillCounts {
    private val filters = StartupHooks<(Npc) -> Boolean>()

    /** Register from a plugin's `startup()`. */
    public fun register(filter: (npc: Npc) -> Boolean) {
        filters += filter
    }

    public fun counted(npc: Npc): Boolean = filters.all { it(npc) }
}
