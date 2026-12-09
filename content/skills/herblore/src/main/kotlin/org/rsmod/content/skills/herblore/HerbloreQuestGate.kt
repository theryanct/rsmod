package org.rsmod.content.skills.herblore

import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.game.entity.Player

/**
 * Herblore needs Druidic Ritual when the QuestGates toggle is on (default off): cleaning, potions
 * and the mixes alike (devops 12-09: the mixes skipped it, e.g. extended antifire and sanfew).
 */
public object HerbloreQuestGate {
    /** Druidic Ritual's complete state (druidquest). */
    public const val DRUIDIC_RITUAL_COMPLETE: Int = 4

    public fun allowed(player: Player): Boolean =
        !player.isFeatureOn(Feature.QuestGates) || player.vars[HerbloreVarps.druidquest] >= DRUIDIC_RITUAL_COMPLETE

    /** True when allowed; otherwise says why. */
    public fun ProtectedAccess.passesQuestGate(): Boolean {
        if (allowed(player)) return true
        mes("You need to complete Druidic Ritual to use the Herblore skill.")
        return false
    }
}
