package org.rsmod.game

/**
 * A cheap global counter of world-visible changes that reach clients only at the end of the
 * cycle (loc/obj/npc add/del/change, npc say/anim). The NOOP detector compares it before and
 * after an op script to tell "handled but nothing happened" from "changed the world". Game
 * thread only.
 */
public object WorldMutations {
    @JvmStatic public var count: Long = 0
        private set

    @JvmStatic
    public fun bump() {
        count++
    }
}
