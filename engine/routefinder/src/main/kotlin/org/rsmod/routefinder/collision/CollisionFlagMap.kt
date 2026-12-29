package org.rsmod.routefinder.collision

import java.util.BitSet

public class CollisionFlagMap(public val flags: Array<IntArray?> = arrayOfNulls(TOTAL_ZONE_COUNT)) {
    public inline val defaultFlag: Int
        inline get() = DEFAULT_COLLISION_FLAG

    /** Zones still shared with the map [shareZonesOf] took them from; null on a map that never did. */
    private var shared: BitSet? = null

    /**
     * Uses [source]'s zones in this map without copying them, copy on write: the first write to a
     * zone (through [set], [add], [remove] or [allocateIfAbsent]) gives this map its own copy of
     * that zone, so [source] never changes (rsmod-backlog#1101: the test worlds' copy of the
     * game's map shared the zone arrays, and collision leaked from one test into the rest).
     */
    public fun shareZonesOf(source: CollisionFlagMap) {
        source.flags.copyInto(flags)
        val bits = shared?.apply { clear() } ?: BitSet(TOTAL_ZONE_COUNT).also { shared = it }
        for (i in flags.indices) {
            if (flags[i] != null) bits.set(i)
        }
    }

    /** The zone's own array to write into: a shared zone is copied first. */
    private fun owned(zoneIndex: Int): IntArray? {
        val tiles = flags[zoneIndex] ?: return null
        val bits = shared
        if (bits == null || !bits.get(zoneIndex)) return tiles
        val copy = tiles.copyOf()
        flags[zoneIndex] = copy
        bits.clear(zoneIndex)
        return copy
    }

    /**
     * Gets the collision bitmask of tile in coordinates ([absoluteX], [absoluteZ], [level]).
     *
     * If the zone respective to the input coordinates has not been allocated, [defaultFlag] will be
     * returned instead.
     */
    public operator fun get(absoluteX: Int, absoluteZ: Int, level: Int): Int {
        val zoneIndex = zoneIndex(absoluteX, absoluteZ, level)
        val tileIndex = tileIndex(absoluteX, absoluteZ)
        return flags[zoneIndex]?.get(tileIndex) ?: DEFAULT_COLLISION_FLAG
    }

    /**
     * Sets the collision bitmask of tile in coordinates ([absoluteX], [absoluteZ], [level]) to
     * [mask].
     *
     * If the zone respective to the input coordinates has not been previously set, it will be
     * allocated before setting the [mask] bitflag onto the tile.
     */
    public operator fun set(absoluteX: Int, absoluteZ: Int, level: Int, mask: Int) {
        val tiles =
            owned(zoneIndex(absoluteX, absoluteZ, level))
                ?: allocateIfAbsent(absoluteX, absoluteZ, level)
        tiles[tileIndex(absoluteX, absoluteZ)] = mask
    }

    /**
     * Appends the collision [mask] into the already-existing bitflags located on coordinates
     * ([absoluteX], [absoluteZ], [level]).
     *
     * If the zone respective to the input coordinates has not been previously set, it will be
     * allocated before applying the [mask] bitflag onto the tile.
     */
    public fun add(absoluteX: Int, absoluteZ: Int, level: Int, mask: Int) {
        // If the zone has not been allocated previously - the `set`
        // operator will allocate/initialize it. We do _not_ want the
        // `defaultFlag` value to be used. This is why we don't use
        // the `get` operator and instead redeclare similar code below.
        val zoneIndex = zoneIndex(absoluteX, absoluteZ, level)
        val tileIndex = tileIndex(absoluteX, absoluteZ)
        val currentFlags = flags[zoneIndex]?.get(tileIndex) ?: 0
        this[absoluteX, absoluteZ, level] = currentFlags or mask
    }

    public fun remove(absoluteX: Int, absoluteZ: Int, level: Int, mask: Int) {
        val currentFlags = this[absoluteX, absoluteZ, level]
        this[absoluteX, absoluteZ, level] = currentFlags and mask.inv()
    }

    /**
     * Allocates and initializes the collision flags for the zone that can be found in coordinates
     * ([absoluteX], [absoluteZ], [level]). If the zone has already been allocated then nothing will
     * be performed.
     *
     * The x and z-coordinate can range anywhere between 0-7 tiles in respect to the zone base
     * coordinates. For example, calling this method with the arguments (3202, 3204, [level]) will
     * have the same results as calling it with (3200, 3200, [level]).
     */
    public fun allocateIfAbsent(absoluteX: Int, absoluteZ: Int, level: Int): IntArray {
        val zoneIndex = zoneIndex(absoluteX, absoluteZ, level)
        val existingFlags = owned(zoneIndex)
        if (existingFlags != null) return existingFlags
        val tileFlags = IntArray(ZONE_TILE_COUNT)
        flags[zoneIndex] = tileFlags
        return tileFlags
    }

    /**
     * Deallocates the collision flags for the zone that can be found in coordinates ([absoluteX],
     * [absoluteZ], [level]).
     *
     * The x and z-coordinate can range anywhere between 0-7 tiles in respect to the zone base
     * coordinates. For example, calling this method with the arguments (3202, 3204, [level]) will
     * have the same results as calling it with (3200, 3200, [level]).
     */
    public fun deallocateIfPresent(absoluteX: Int, absoluteZ: Int, level: Int) {
        val zoneIndex = zoneIndex(absoluteX, absoluteZ, level)
        flags[zoneIndex] = null
        shared?.clear(zoneIndex)
    }

    public fun isZoneAllocated(absoluteX: Int, absoluteZ: Int, level: Int): Boolean {
        return flags[zoneIndex(absoluteX, absoluteZ, level)] != null
    }

    public companion object {
        public const val DEFAULT_COLLISION_FLAG: Int = -1

        private const val TOTAL_ZONE_COUNT: Int = 2048 * 2048 * 4
        private const val ZONE_TILE_COUNT: Int = 8 * 8

        private fun tileIndex(x: Int, z: Int): Int = (x and 0x7) or ((z and 0x7) shl 3)

        private fun zoneIndex(x: Int, z: Int, level: Int): Int =
            ((x shr 3) and 0x7FF) or (((z shr 3) and 0x7FF) shl 11) or ((level and 0x3) shl 22)
    }
}
