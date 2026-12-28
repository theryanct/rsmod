package org.rsmod.content.areas.misc.warriorsguild

import org.rsmod.api.config.refs.invs
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.Inventory
import org.rsmod.game.type.obj.ObjType

/**
 * The defenders in the order they are earned (Wiki "Defender": bronze to rune on the top floor,
 * 1/50 each, then dragon in the basement, 1/100). A tier is 1 (bronze) .. 8 (dragon); 0 is none.
 *
 * What a player "has" (Wiki "Defender": "Once the defender is obtained and you've left the room, it
 * can be banked and the next defender will still drop regardless of whether it is in the player's
 * inventory"): carried, worn or banked. Other storage (the POH armour case) does not count. Defenders
 * a player already got before this room was built count the same way.
 */
object Defenders {
    const val NONE: Int = 0
    const val BRONZE: Int = 1
    const val RUNE: Int = 7
    const val DRAGON: Int = 8

    fun obj(tier: Int): ObjType = WarriorsGuildObjs.defenders[tier - 1]

    /** The tier [obj] counts as: a plain defender, or another form ([WarriorsGuildObjs.defenderForms]). */
    fun tierOf(obj: Int): Int {
        val plain = WarriorsGuildObjs.defenders.indexOfFirst { it.id == obj } + 1
        if (plain != NONE) return plain
        return WarriorsGuildObjs.defenderForms.firstOrNull { it.first.id == obj }?.second ?: NONE
    }

    /** The best defender carried, worn or banked. */
    fun bestOwned(player: Player): Int =
        maxOf(best(player.inv), best(player.worn), player.invMap[invs.bank]?.let(::best) ?: NONE)

    /** The top floor's drop for a player who has [owned]: the next defender, at most rune. */
    fun topFloorTier(owned: Int): Int = minOf(owned + 1, RUNE)

    private fun best(inv: Inventory): Int =
        inv.objs.maxOfOrNull { obj -> if (obj == null) NONE else tierOf(obj.id) } ?: NONE
}
