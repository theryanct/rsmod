package org.rsmod.api.specials.events

import org.rsmod.events.UnboundEvent
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player

/**
 * [player]'s ancient mace special ("Favour of the War God") has rolled [damage] against [target],
 * published before the hit is queued, so content can react first: Another Slice of H.A.M.'s
 * Sigmund loses his protection prayers to it.
 */
public data class AncientMaceSpecialEvent(
    public val player: Player,
    public val target: Npc,
    public val damage: Int,
) : UnboundEvent
