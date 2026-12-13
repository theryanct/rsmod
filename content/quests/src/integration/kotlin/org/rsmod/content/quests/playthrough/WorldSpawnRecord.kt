package org.rsmod.content.quests.playthrough

import org.rsmod.map.CoordGrid

/** A world spawn seen during a value: label, its type id and the id of the form shown at these vars. */
internal data class SpawnSeen(val label: String, val baseId: Int, val shownId: Int)

/** One recorded world spawn: its tile and the npc type standing there. */
internal data class SpawnKey(val coords: CoordGrid, val typeId: Int)

/** Records one visible world spawn; the first sighting of a key wins. */
internal fun recordWorldSpawn(spawns: MutableMap<SpawnKey, SpawnSeen>, coords: CoordGrid, seen: SpawnSeen) {
    spawns.putIfAbsent(SpawnKey(coords, seen.baseId), seen)
}
