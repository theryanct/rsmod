package org.rsmod.api.combat

import org.rsmod.api.config.refs.objs
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.isType
import org.rsmod.game.type.obj.Wearpos

/**
 * The Neitiznot shield against trolls' thrown rocks (rsmod-backlog#1384). Wiki "Neitiznot shield": it "reduces the maximum
 * damage taken from rocks thrown by ice troll females and thrower trolls from 6 to 2, as well as reducing the maximum hit of
 * the Ice Troll King's throwing rock attacks from 7 to 2"; Mod Ash, 29 October 2020: "Changes the damage roll from 0-6 to
 * 0-2 for trolls' rock-throwing attacks ... the females, the thrower trolls and the ones encountered in a quest-specific
 * battle area during the Fremennik Isles quest." Every npc ranged attack goes through [NvPCombat], the bosses' specs too.
 */
public object TrollRocks {
    /** With the shield, a rock rolls 0..2. */
    public const val SHIELDED_MAX: Int = 2

    /**
     * The rock-throwing trolls, by cache name: the ice troll females (fris_trollf*: the Isles, its quest battle, and the
     * low-xp copy), the thrower trolls (Troll Stronghold area and Death Plateau), and the Ice Troll King.
     */
    public val THROWERS: Set<String> =
        setOf("fris_trollf", "fris_trollf_lowxp", "fris_trollf_pc", "fris_troll_king_true") +
            (1..5).map { "troll_thrower$it" } +
            (1..5).map { "death_troll_thrower$it" }

    /** [maxHit] of a ranged attack by [npc] on [target]: cut to [SHIELDED_MAX] when a troll throws at the shield. */
    public fun maxHit(npc: String, target: Player, maxHit: Int): Int =
        if (npc in THROWERS && target.worn[Wearpos.LeftHand.slot].isType(objs.neitiznot_shield)) {
            minOf(maxHit, SHIELDED_MAX)
        } else {
            maxHit
        }
}
