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

    private val maxHits = LinkedHashMap<String, (Player, Npc, String, String?) -> Boolean>()

    /**
     * [rule] true: [Player]'s attack on that [Npc] lands and deals the player's own max hit for it, no accuracy or damage
     * roll (Araxxor's hatched araxytes: "Players will always max hit when attacking the hatched araxytes with ... crush
     * weapons, or heavy Ranged weapon", Wiki "Araxxor/Strategies"). The rule gets the attack's style ("melee" or
     * "ranged": only those two ask) and its type in lower case ("crush", "heavy", ...; null if none). Keyed by [owner] as
     * [registerSureHit].
     */
    public fun registerMaxHit(owner: String, rule: (player: Player, npc: Npc, style: String, type: String?) -> Boolean) {
        maxHits[owner] = rule
    }

    /** Whether some rule makes [source]'s [style] attack of [type] on [target] a max hit; false for a player target. */
    public fun isMaxHit(source: Player, target: PathingEntity, style: String, type: String?): Boolean =
        target is Npc && maxHits.isNotEmpty() && maxHits.values.any { it(source, target, style, type) }

    /** Removes [owner]'s rules. */
    public fun remove(owner: String) {
        sureHits.remove(owner)
        maxHits.remove(owner)
    }

    /** Tests: no rules. */
    public fun clear() {
        sureHits.clear()
        maxHits.clear()
    }
}
