package org.rsmod.api.death

import java.util.concurrent.ConcurrentHashMap

/**
 * Objs a quest needs the player to carry that monsters drop (Imp Catcher's beads): never noted by
 * the NotedDrops feature, whose noted form no quest hand-in counts (manager 12-09: "that blocks
 * play"). Quest content registers them at startup (QuestSpecRunner: each spec's `[item_sources]`
 * drop objs and `[[drops]]` objs).
 */
public object QuestDropItems {
    private val ids: MutableSet<Int> = ConcurrentHashMap.newKeySet()

    public fun register(id: Int) {
        ids += id
    }

    public operator fun contains(id: Int): Boolean = id in ids
}
