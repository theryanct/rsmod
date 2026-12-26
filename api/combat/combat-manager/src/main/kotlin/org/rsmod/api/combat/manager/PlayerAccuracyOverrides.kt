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

    private val maxHitCuts = LinkedHashMap<String, (Player, Npc, String) -> Int>()

    /**
     * [rule]: how much lower [Player]'s max hit is for this one attack on that [Npc] (0: none). It is taken off where
     * PlayerAttackManager works out a player's max hit on an npc, before the damage roll, so the attack's own max (its
     * style, spell, special and bolt) is the one cut, also for the specials that roll their own damage from that max
     * (the Eclipse Moon's glancing hits: "Glancing attacks reduce your max hit by 12", Wiki "Moons of
     * Peril/Strategies"). The rule gets the attack's style ("melee", "ranged" or "magic"). It is asked once each time
     * a max is worked out: once a roll, so each hit of a many-hit special by itself. The bow specials (magic shortbow
     * and (i), magic longbow, magic comp bow, seercull) cut their own bow-spec max the same way. Our choice, not
     * sourced: a part of a hit rolled from no max is never cut (the Saradomin sword's extra 1-16 Magic hit), and a flat
     * part added after the roll stays whole (the granite hammer's +5: its roll up to the cut max - 5, then + 5).
     * Keyed by [owner] as [registerSureHit].
     */
    public fun registerMaxHitCut(owner: String, rule: (player: Player, npc: Npc, style: String) -> Int) {
        maxHitCuts[owner] = rule
    }

    /**
     * [max] less the largest cut a rule gives [source]'s [style] attack on [target]. Never above [max], and never below
     * 1 while [max] is 1 or more: the rolls take 1..max, and a hit that lands deals 1 at least.
     */
    public fun cutMaxHit(source: Player, target: PathingEntity, style: String, max: Int): Int {
        if (target !is Npc || maxHitCuts.isEmpty()) return max
        val cut = maxHitCuts.values.maxOf { it(source, target, style) }.coerceAtLeast(0)
        return (max - cut).coerceIn(minOf(1, max), max)
    }

    /** Removes [owner]'s rules. */
    public fun remove(owner: String) {
        sureHits.remove(owner)
        maxHits.remove(owner)
        maxHitCuts.remove(owner)
    }

    /** Tests: no rules. */
    public fun clear() {
        sureHits.clear()
        maxHits.clear()
        maxHitCuts.clear()
    }
}
