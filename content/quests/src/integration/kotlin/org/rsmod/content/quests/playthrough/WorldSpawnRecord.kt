package org.rsmod.content.quests.playthrough

import org.rsmod.map.CoordGrid

/** A world spawn seen during a value: label, its type id and the id of the form shown at these vars. */
internal data class SpawnSeen(val label: String, val baseId: Int, val shownId: Int)

/** One recorded world spawn: its tile, the npc type standing there and the form it showed. */
internal data class SpawnKey(val coords: CoordGrid, val typeId: Int, val shownId: Int)

/**
 * Records one visible world spawn. Each form a spawn shows during a value is its own record
 * (rsmod-backlog#1446): a part test that changes the vars mid-value (Aimeri unfed 8704, then
 * healed 8705) has both forms seen, not only the first.
 */
internal fun recordWorldSpawn(spawns: MutableMap<SpawnKey, SpawnSeen>, coords: CoordGrid, seen: SpawnSeen) {
    spawns.putIfAbsent(SpawnKey(coords, seen.baseId, seen.shownId), seen)
}
