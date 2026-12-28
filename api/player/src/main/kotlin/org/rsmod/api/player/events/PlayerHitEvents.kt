package org.rsmod.api.player.events

import org.rsmod.events.UnboundEvent
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.Hit

public class PlayerHitEvents {
    /**
     * A hit [player] has taken, for every player at once (published by the standard hit processor). [dealt] is what it
     * really took: its damage cut to the hitpoints left, 0 when none were lost (an enchanted onyx bolt heals from it).
     */
    public data class AnyImpact(public val player: Player, public val hit: Hit, public val dealt: Int) : UnboundEvent
}
