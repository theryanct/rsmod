package org.rsmod.content.skills.thieving

import org.rsmod.api.config.refs.varps
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.type.varp.VarpType

/**
 * Stall owners who remember a thief: East Ardougne's market (rsmod-backlog#1209) and the Kourend
 * Castle baker (rsmod-backlog#1214). Thieving calls [remember] on each theft from a stall in one of
 * the [Market]s; the owners' Talk-to and Trade (quests module, StallOwnerRefusals) ask [refuses].
 *
 * Each owner keeps the `playtime` until which he refuses, in a saved varp: `playtime` only counts
 * while logged in, so a logout neither resets nor shortens the wait (Wiki "Silk merchant": "Logging
 * out will not reset the duration"; Wiki "Stall": "within the last 20 minutes (in-game time)"). One
 * varp per owner, not one shared: the owners forget independently and for different times, and each
 * value is a full `playtime` count, so two of them can't share one 32-bit varp.
 *
 * Built: the spice seller, Erin (the silver merchant) and the Kourend Castle baker. Not built (no
 * sourced refusal line, or the owner isn't spawned): the gem merchant, the fur trader, the Ardougne
 * bakers (so Wiki "Baker"'s "If players steal from one baker and then go to the other, they still
 * call the guards", which is about those two, isn't built either).
 */
public object StallOwnerMemory {
    /**
     * Where a theft happened. The silver and bakery stalls are one loc id in Ardougne and in Kourend
     * Castle (Wiki "Silver stall" 11734, "Bakery stall" 11730), so the place picks the owner.
     */
    public enum class Market {
        Ardougne,
        KourendCastle,
    }

    /** A stall owner, his stall, his saved varp and how long he remembers (ticks of `playtime`). */
    public enum class Owner(internal val ticks: Int) {
        /**
         * Wiki "Spice seller": "He cannot be talked to or traded with for six minutes after a player
         * has stolen from the spice stall." 6 min = 360 s / 0.6 s per tick = 600 ticks.
         */
        SpiceSeller(600),

        /**
         * Erin, the silver merchant. Wiki "Silver merchant" gives only "a certain amount of time",
         * so the Wiki "Stall" page's general rule is used: "Stall owners will not talk to players if
         * they have stolen from their stall within the last 20 minutes". 20 min = 2000 ticks.
         */
        SilverMerchant(2000),

        /**
         * The Kourend Castle baker. Wiki "Baker": "if a player attempts to trade or talk with the
         * bakers having stolen from their stalls within the previous 15 minutes, the bakers will not
         * only refuse to trade or talk with the player; they will alert the guards." 15 min = 900 s /
         * 0.6 s per tick = 1500 ticks. The guards aren't called (stall guard aggro isn't modelled).
         */
        Baker(1500),
    }

    /** Called by Thieving after a theft from a stall ([locId]) in [market]. */
    public fun remember(player: Player, locId: Int, market: Market) {
        val owner = ownerOf(locId, market) ?: return
        VarPlayerIntMapSetter.set(player, varp(owner), player.vars[varps.playtime] + owner.ticks)
    }

    /** Whether [owner] still remembers [player] stealing from his stall. */
    public fun refuses(player: Player, owner: Owner): Boolean =
        player.vars[varps.playtime] < player.vars[varp(owner)]

    private fun ownerOf(locId: Int, market: Market): Owner? =
        when (market) {
            Market.Ardougne ->
                when (locId) {
                    StallOwnerLocs.spice_stall.id -> Owner.SpiceSeller
                    StallOwnerLocs.silver_stall.id -> Owner.SilverMerchant
                    else -> null
                }
            Market.KourendCastle -> if (locId == StallOwnerLocs.bakery_stall.id) Owner.Baker else null
        }

    private fun varp(owner: Owner): VarpType =
        when (owner) {
            Owner.SpiceSeller -> StallOwnerVarps.spice_until
            Owner.SilverMerchant -> StallOwnerVarps.silver_until
            Owner.Baker -> StallOwnerVarps.baker_until
        }
}

internal object StallOwnerLocs : LocReferences() {
    /** Wiki "Spice stall" id 11733 (East Ardougne market; Prifddinas and Fortis use other locs). */
    val spice_stall = find("spicethiefstall")

    /**
     * Wiki "Silver stall" id 11734: East Ardougne market and Kourend Castle; only the Ardougne one
     * is Erin's (Thieving checks the bounds before [StallOwnerMemory.remember]).
     */
    val silver_stall = find("silverthiefstall")

    /**
     * Wiki "Bakery stall" id 11730: East Ardougne market and Kourend Castle; only the Kourend Castle
     * one has a built owner (the Ardougne bakers aren't spawned).
     */
    val bakery_stall = find("cakethiefstall")
}

/**
 * Saved per character (world range varps 65843-65844, 65850): the `playtime` until he refuses;
 * 0 = never.
 */
internal object StallOwnerVarps : VarpReferences() {
    val spice_until = find("spice_stall_thief_until")
    val silver_until = find("silver_stall_thief_until")
    val baker_until = find("baker_stall_thief_until")
}

internal object StallOwnerVarpBuilds : VarpBuilder() {
    init {
        build("spice_stall_thief_until")
        build("silver_stall_thief_until")
        build("baker_stall_thief_until")
    }
}
