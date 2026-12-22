package org.rsmod.content.bosses.toolkit

import org.rsmod.game.entity.Npc
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.npc.NpcTypeList

/**
 * A boss whose npc id says which style he protects or uses (demonic gorillas: one id per protection prayer, the cache
 * drawing the overhead). [groups] are his colours (version 1, version 2): each maps every style to the npc of that
 * colour. [show] puts him in the npc of his own colour for a style; he stays the same npc (his hitpoints, target, kill
 * count and drops are his spawn's), only his look and his keyed hit/timer scripts change. A respawn clears it
 * (NpcDeathScript resets the transmog).
 */
public class BossStyleForms(private val groups: List<Map<HitType, String>>) {
    init {
        require(groups.isNotEmpty()) { "style forms need at least one group" }
        val all = groups.flatMap { it.values }
        require(all.size == all.toSet().size) { "an npc in two style forms: $all" }
        require(groups.all { HitType.Typeless !in it }) { "a style form is melee, ranged or magic" }
    }

    /** Every npc name of every group. */
    public val names: Set<String> = groups.flatMap { it.values }.toSet()

    private fun groupOf(name: String): Map<HitType, String>? = groups.firstOrNull { name in it.values }

    /** The style of the npc named [name]; null when it isn't one of the forms. */
    public fun styleOf(name: String): HitType? = groupOf(name)?.entries?.firstOrNull { it.value == name }?.key

    /** The style [npc] shows now (his transmog, else his spawn). */
    public fun shown(npc: Npc): HitType? = styleOf(npc.visType.internalName ?: return null)

    /** The npc of [name]'s group for [style]; null when [name] isn't a form or its group has no such style. */
    public fun formFor(name: String, style: HitType): String? = groupOf(name)?.get(style)

    /** [npc] shows [style] in his own colour (his spawn's group): his spawn's own id is a reset, any other a transmog. */
    public fun show(npc: Npc, style: HitType, types: NpcTypeList) {
        val base = npc.type.internalName ?: return
        val name = formFor(base, style) ?: return
        if (name == base) {
            if (npc.transmog != null) npc.resetTransmog()
            return
        }
        val type = types.values.firstOrNull { it.internalName == name } ?: error("style form: no npc '$name'")
        npc.transmog(type, Int.MAX_VALUE)
    }
}

/**
 * Misses in a row of a boss's attacks, by npc: after [misses] in a row he changes style (demonic gorillas: three,
 * "no damage is taken, regardless if the player's protection prayer blocked them or not"). The caller says what an
 * attack did ([record]); attacks that don't count (the gorilla's boulder) are never recorded.
 */
public class BossMisses(private val misses: Int) {
    init {
        require(misses >= 1) { "misses must be at least 1" }
    }

    private val inRow = java.util.IdentityHashMap<Npc, Int>()

    /** One of [npc]'s counted attacks: [missed] or not. True: that was the [misses]th in a row, and the count starts again. */
    public fun record(npc: Npc, missed: Boolean): Boolean {
        if (!missed) {
            inRow.remove(npc)
            return false
        }
        val n = (inRow[npc] ?: 0) + 1
        if (n >= misses) {
            inRow.remove(npc)
            return true
        }
        inRow[npc] = n
        return false
    }

    /** Misses in a row so far. */
    public fun count(npc: Npc): Int = inRow[npc] ?: 0

    /** [npc] died, respawned or changed style some other way. */
    public fun reset(npc: Npc) {
        inRow.remove(npc)
    }
}
