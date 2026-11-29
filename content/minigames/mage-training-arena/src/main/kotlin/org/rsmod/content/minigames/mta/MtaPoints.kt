package org.rsmod.content.minigames.mta

import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.game.entity.Player
import org.rsmod.game.type.varbit.VarBitType

/**
 * Pizazz point storage (one cache varbit per room, see [MtaVarbits]). The rooms (later branches)
 * credit points with [add]; the shop spends them with [spend]. Totals are capped per room.
 */
internal object MtaPoints {
    private fun varbit(room: MtaRoom): VarBitType =
        when (room) {
            MtaRoom.Telekinetic -> MtaVarbits.points_tele
            MtaRoom.Alchemist -> MtaVarbits.points_alchem
            MtaRoom.Enchantment -> MtaVarbits.points_encha
            MtaRoom.Graveyard -> MtaVarbits.points_grave
        }

    fun get(player: Player, room: MtaRoom): Int = player.vars[varbit(room)]

    /** All four totals in [MtaRoom] order. */
    fun all(player: Player): IntArray = IntArray(MtaRoom.entries.size) { get(player, MtaRoom.entries[it]) }

    fun set(player: Player, room: MtaRoom, value: Int) {
        VarPlayerIntMapSetter.set(player, varbit(room), value.coerceIn(0, room.cap))
    }

    /** Adds [amount] (capped at the room's maximum) and returns the new total. */
    fun add(player: Player, room: MtaRoom, amount: Int): Int {
        set(player, room, get(player, room) + amount)
        return get(player, room)
    }

    /** Takes [count] x [reward]'s price from every room. The caller checks affordability first. */
    fun spend(player: Player, reward: MtaReward, count: Int) {
        for (room in MtaRoom.entries) {
            val cost = reward.cost(room) * count
            if (cost > 0) {
                set(player, room, get(player, room) - cost)
            }
        }
    }
}
