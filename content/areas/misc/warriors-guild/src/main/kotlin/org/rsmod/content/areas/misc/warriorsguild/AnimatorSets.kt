package org.rsmod.content.areas.misc.warriorsguild

import org.rsmod.api.invtx.add
import org.rsmod.api.invtx.invDel
import org.rsmod.api.invtx.invTransaction
import org.rsmod.api.invtx.select
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.obj.ObjType

/**
 * The seven armour sets the magical animator takes (Wiki "Magical Animator": a full helm, platebody
 * and platelegs of one metal; no trimmed or god sets) and the set Shanomi is holding.
 *
 * From the moment a set goes into the animator until its armour is killed, the set is held in
 * varbit warguild_armour_type (1-7: [Set.index]; 0: none). Inferred by its name and range (three
 * bits, seven sets): no client script reads it and the cache has no other use for it. A kill clears
 * the hold and the armour's drop table gives the pieces back (with the Wiki's breakage); anything
 * else (the five minutes running out, a logout, a crash, a death) leaves the hold for Shanomi to hand
 * back. The set comes back exactly once: the hold is cleared in the same tick the pieces are given.
 */
object AnimatorSets {
    class Set(val index: Int, val metal: String) {
        val helm: ObjType get() = WarriorsGuildObjs.helms.getValue(metal)
        val body: ObjType get() = WarriorsGuildObjs.bodies.getValue(metal)
        val legs: ObjType get() = WarriorsGuildObjs.legs.getValue(metal)
        val npc: NpcType get() = WarriorsGuildNpcs.armours.getValue(metal)

        val pieces: List<ObjType> get() = listOf(helm, body, legs)
    }

    val METALS: List<String> = listOf("bronze", "iron", "steel", "black", "mithril", "adamant", "rune")

    val all: List<Set> = METALS.mapIndexed { i, metal -> Set(i + 1, metal) }

    fun byIndex(index: Int): Set? = all.firstOrNull { it.index == index }

    fun byNpc(npc: Int): Set? = all.firstOrNull { it.npc.id == npc }

    fun isPiece(obj: Int): Boolean = all.any { set -> set.pieces.any { it.id == obj } }

    /** The first full set (in metal order) [player] carries. */
    fun carried(player: Player): Set? =
        all.firstOrNull { set -> set.pieces.all { piece -> player.inv.contains(piece) } }

    fun held(player: Player): Set? = byIndex(player.vars[WarriorsGuildVarBits.armourType])

    /** Takes [set] from the pack and holds it (one tick: the pieces and the hold change together). */
    fun take(player: Player, set: Set): Boolean {
        if (held(player) != null) return false
        val tx = player.invDel(player.inv, set.helm, 1, set.body, 1, set.legs, 1)
        if (tx.failure) return false
        VarPlayerIntMapSetter.set(player, WarriorsGuildVarBits.armourType, set.index)
        return true
    }

    enum class Return {
        NothingHeld,
        NoSpace,
        Returned,
    }

    /** Shanomi hands the held set back: all three pieces or none, and the hold cleared with them. */
    fun returnHeld(player: Player): Return {
        val set = held(player) ?: return Return.NothingHeld
        // One transaction: all three pieces fit, or none is given (any free slots, not slots 0-2).
        val tx =
            player.invTransaction(player.inv) {
                val into = select(player.inv)
                for (piece in set.pieces) add(into, piece.id, count = 1)
            }
        if (tx.failure) return Return.NoSpace
        VarPlayerIntMapSetter.set(player, WarriorsGuildVarBits.armourType, 0)
        return Return.Returned
    }

    /** The armour was killed: its drop table gives the pieces, so the hold ends. */
    fun releaseOnKill(player: Player, set: Set) {
        if (held(player) === set) VarPlayerIntMapSetter.set(player, WarriorsGuildVarBits.armourType, 0)
    }
}
