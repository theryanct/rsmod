package org.rsmod.api.npc.headbar

/**
 * The headbar fill (in [segments]) for [currHp] of [maxHp]: floored, but never 0 while the npc is
 * alive. A plain floor showed an empty bar at 1 hp whenever `maxHp > segments` (the Temple
 * guardian has 45 hp on the 30-segment bar), so a living npc looked dead (2026-11-29).
 */
public fun headbarFill(segments: Int, currHp: Int, maxHp: Int): Int {
    val fill = (currHp * segments) / maxHp
    return if (currHp > 0 && fill == 0) 1 else fill
}
