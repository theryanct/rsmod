package org.rsmod.content.other.teleportjewellery

import org.rsmod.map.CoordGrid

/**
 * The Wilderness level teleports check (teleport jewellery, and the spells, tablets and scrolls).
 * Wiki "Wilderness" (Teleport restrictions): teleports don't work above level 20, except the
 * members' level-30 list (glory, combat bracelet, skills necklace, ring of wealth, slayer ring, ...).
 */
public object WildernessLevel {
    /** Wiki "Wilderness": the limit for every teleport not on the level-30 list. */
    public const val TELEPORT_MAX: Int = 20

    /** Authored (not Wiki), the line jewellery and the diary items already give. */
    public fun refusal(max: Int): String = "You can't use this teleport after level $max Wilderness."

    /** Surface wilderness (x 2944-3391, z 3520-3967) and its dungeons (z 9920+). */
    public fun of(coords: CoordGrid): Int {
        if (coords.x !in 2944..3391) return 0
        return when (coords.z) {
            in 3520..3967 -> (coords.z - 3520) / 8 + 1
            in 9920..10367 -> (coords.z - 9920) / 8 + 1
            else -> 0
        }
    }
}
