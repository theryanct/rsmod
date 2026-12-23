package org.rsmod.api.combat.manager

import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player

/**
 * Player-vs-npc accuracy a content script fixes: a registered rule that answers true makes the player's accuracy
 * roll against that npc succeed without rolling (Tormented Demon: "Attacking them while defenseless will provide 100%
 * accuracy meaning guaranteed hits", Wiki "Tormented Demon").
 *
 * Off by default: with no rule registered every roll is the normal one, and a rule only decides for the npcs it
 * answers true for.
 */
public object PlayerAccuracyOverrides {
    private val sureHits = LinkedHashMap<String, (Player, Npc) -> Boolean>()

    /**
     * [rule] true: [Player]'s attack on that [Npc] lands (no accuracy roll). Keyed by [owner]: registering the same
     * owner again replaces its rule (scripts start once per boot, tests boot again).
     */
    public fun registerSureHit(owner: String, rule: (player: Player, npc: Npc) -> Boolean) {
        sureHits[owner] = rule
    }

    /** Whether some rule makes [source]'s attack on [target] a sure hit; false for a player target. */
    public fun isSureHit(source: Player, target: PathingEntity): Boolean =
        target is Npc && sureHits.isNotEmpty() && sureHits.values.any { it(source, target) }

    /** Removes [owner]'s rule. */
    public fun remove(owner: String) {
        sureHits.remove(owner)
    }

    /** Tests: no rules. */
    public fun clear() {
        sureHits.clear()
    }
}
