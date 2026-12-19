package org.rsmod.game.map

import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap
import it.unimi.dsi.fastutil.ints.IntOpenHashSet
import org.rsmod.map.CoordGrid
import org.rsmod.map.square.MapSquareKey
import org.rsmod.map.util.FastPack

/**
 * Which tiles of the static map have something to stand on: coloured ground, or an object lying
 * over the tile (a deck, a plank). The collision map can't tell, as open air has no flags and so
 * counts as walkable. Filled when the map is loaded, read-only after that.
 */
public class FloorMap {
    private val squares = IntOpenHashSet()

    /** One bit per tile of a zone. */
    private val zones = Int2LongOpenHashMap()

    /** Marks [square] as known: its tiles without a floor are open air from now on. */
    public fun load(square: MapSquareKey) {
        squares.add(square.id)
    }

    public fun add(coords: CoordGrid) {
        val zone = FastPack.zoneKey(coords)
        zones.put(zone, zones.get(zone) or bit(coords))
    }

    /** False only for open air. A map square that was never loaded (a private copy) counts as floor. */
    public fun hasFloor(coords: CoordGrid): Boolean =
        !squares.contains(FastPack.mapSquareKey(coords)) ||
            zones.get(FastPack.zoneKey(coords)) and bit(coords) != 0L

    private fun bit(coords: CoordGrid): Long = 1L shl ((coords.x and 0x7) or ((coords.z and 0x7) shl 3))
}
