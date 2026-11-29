package org.rsmod.routefinder.util

public object Rotations {
    public fun rotate(angle: Int, dimensionA: Int, dimensionB: Int): Int =
        if (angle and 0x1 != 0) {
            dimensionB
        } else {
            dimensionA
        }

    /**
     * Only the low 4 bits are directions (N/E/S/W). Some caches set higher bits too (Varrock's
     * fai_varrock_stairs_top: 30 = 0b11110): unmasked, `30 shr 1` turned all four sides blocked at
     * angle 3 and the stairs became unreachable ("I can't reach that", Juliet's house).
     */
    public fun rotate(angle: Int, blockAccessFlags: Int): Int {
        val flags = blockAccessFlags and 0xF
        return if (angle == 0) flags else ((flags shl angle) and 0xF) or (flags shr (4 - angle))
    }
}
