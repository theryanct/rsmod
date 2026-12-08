package org.rsmod.api.player.wilderness

import org.rsmod.map.CoordGrid

/**
 * The Wilderness level at a tile: 1 at its southern edge, one more every 8 tiles north (surface
 * z 3520-3967, the dungeons below at z 9920-10367, x 2944-3391); 0 outside. Same rule the diary
 * teleport limits use.
 */
public object Wilderness {
    public fun level(coords: CoordGrid): Int {
        if (coords.x !in 2944..3391) return 0
        return when (coords.z) {
            in 3520..3967 -> (coords.z - 3520) / 8 + 1
            in 9920..10367 -> (coords.z - 9920) / 8 + 1
            else -> 0
        }
    }

    public fun inside(coords: CoordGrid): Boolean = level(coords) > 0
}
