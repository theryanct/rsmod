package org.rsmod.api.death

import java.util.concurrent.ConcurrentHashMap

/**
 * Objs a quest needs the player to carry that monsters drop (Imp Catcher's beads): never noted by
 * the NotedDrops feature, whose noted form no quest hand-in counts (manager 12-09: "that blocks
 * play"). Two sources, both live at server startup: the `quest_drop_items.tsv` table here (quest-only
 * drops, `exempt` rows, from the Wiki's item quest field, checker-verified) and quest content's
 * registrations (QuestSpecRunner: each spec's `[item_sources]` drop and `[[drops]]` objs).
 */
public object QuestDropItems {
    private const val RESOURCE = "quest_drop_items.tsv"

    private val ids: MutableSet<Int> = ConcurrentHashMap.newKeySet()

    /** The table's `exempt` objs, by internal name. */
    public val names: Set<String> by lazy { load() }

    public fun register(id: Int) {
        ids += id
    }

    /** Whether an obj (by id, or its internal [name]) is a quest drop that stays unnoted. */
    public fun exempt(id: Int, name: String?): Boolean = id in ids || (name != null && name in names)

    private fun load(): Set<String> {
        val text = QuestDropItems::class.java.getResourceAsStream(RESOURCE)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: return emptySet()
        return text.lines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.split('\t') }
            .filter { it.getOrNull(1)?.trim() == "exempt" }
            .map { it[0].trim() }
            .toSet()
    }
}
