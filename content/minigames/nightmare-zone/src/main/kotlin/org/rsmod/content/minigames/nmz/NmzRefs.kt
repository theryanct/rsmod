package org.rsmod.content.minigames.nmz

import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.inv.InvReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences

internal object NmzNpcs : NpcReferences() {
    val dominic = find("nzone_host")
}

internal object NmzLocs : LocReferences() {
    /** The lobby vial's multiloc variants (nzone_lobby_vial): a dream is set up when full. */
    val vial_full = find("nzone_lobby_vial_full")
    val vial_empty = find("nzone_lobby_vial_empty")
    val chest = find("nzone_lobby_chest")
    /** Not on the static map: placed in each dream beside the player (Drink = wake up). */
    val arena_vial = find("nzone_arena_vial")
}

internal object NmzObjs : ObjReferences() {
    /** Ring of the gods (i) needs a holy wrench in the pack as well as the points (Wiki). */
    val holy_wrench = find("deal_wrench_blessed")
    val rotg = find("rotg")
}

internal object NmzInterfaces : InterfaceReferences() {
    val game = find("nzone_game")
    val rewards = find("nzone_rewards")
}

internal object NmzComponents : ComponentReferences() {
    val resources = find("nzone_rewards:resources")
    val upgrades = find("nzone_rewards:upgrades")
    val benefits = find("nzone_rewards:benefits")
}

/**
 * The reward chest's cs2 price lookups (nzone_rewards_price): exact prices in
 * [prices], else [prices_k] x 1000 (imbues). Server-sent, read-only for the client.
 */
internal object NmzInvs : InvReferences() {
    val prices = find("ranging_guild_bowshop_skillcape_trimmed")
    val prices_k = find("smithing_iron3")
}

internal object NmzVarps : VarpReferences() {
    val reward_points = find("nzone_rewardpoints")
    /** Server varp (65835): the day (epoch) [NmzVarBits.herbboxes] counts for. */
    val herbbox_day = find("nzone_herbbox_day")
    /** Server varp (65836): 1 while in a dream (a login with it set banks and returns). */
    val in_dream = find("nzone_in_dream")
}

internal object NmzVarpBuilds : VarpBuilder() {
    init {
        build("nzone_herbbox_day")
        build("nzone_in_dream")
    }
}

internal object NmzVarBits : VarBitReferences() {
    /** The dream set up in the vial ([Dream.code]); 0 = none. Drives the lobby vial multiloc. */
    val purchased = find("nzone_purchaseddream")
    val previous = find("nzone_previousdream")
    /** Points in the current dream (20 bits; the in-dream overlay shows it). */
    val current_points = find("nzone_currentpoints")
    val herbboxes = find("nzone_herbboxes_purchased")
}

internal object NmzTimers : TimerReferences() {
    /** Custom timer (65740, world range). */
    val tick = find("nzone_tick")
}

internal object NmzNpcSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<NmzNpcSpawns>("npcs.toml")
    }
}
