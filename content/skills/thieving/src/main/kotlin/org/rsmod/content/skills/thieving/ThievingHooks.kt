package org.rsmod.content.skills.thieving

import org.rsmod.api.player.features.thievingChance
import org.rsmod.api.player.features.thievingNeverFails
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.thievingLvl
import org.rsmod.api.utils.skills.SkillingSuccessRate

/**
 * Thieving's success roll for other modules (quest locks and chests), so they share the skill's
 * formula instead of copying it: the OSRS Wiki low/high success chart at the player's current
 * Thieving level (the same chart pickpocketing starts from, before its glove/cape boosts).
 */
public object ThievingHooks {
    /** The low/high chart chance (0..1) at the player's current Thieving level. */
    public fun ProtectedAccess.thievingRate(low: Int, high: Int): Double =
        SkillingSuccessRate.successRate(low, high, player.thievingLvl.coerceIn(1, MAX_LEVEL), MAX_LEVEL)

    /** One attempt (e.g. picking a quest chest's lock): true on a success. */
    public fun ProtectedAccess.thievingRoll(low: Int, high: Int): Boolean =
        succeeds(thievingRate(low, high))

    /**
     * The final roll for any thieving chance ([chance] already includes gloves/cape/diary boosts):
     * the player's "Thieving success" multiplier (::features, default 1x) is applied and capped at
     * 100%; "never fail" always succeeds. The random roll is drawn either way, so roll order is the
     * same at every setting.
     */
    public fun ProtectedAccess.succeeds(chance: Double): Boolean {
        val roll = random.randomDouble()
        return player.thievingChance(chance) > roll || player.thievingNeverFails
    }

    private const val MAX_LEVEL = 99
}
