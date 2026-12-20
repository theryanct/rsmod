package org.rsmod.api.player.hit.modifier

import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitBuilder

/** [StandardPlayerHitModifier] for a hit that no protection prayer weakens; everything else that changes a hit still does. */
public object ThroughPrayerHitModifier : PlayerHitModifier {
    override fun HitBuilder.modify(target: Player) {
        PlayerHitModifiers.apply(this, target)
    }
}
