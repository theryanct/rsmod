package org.rsmod.content.other.teleportjewellery

import org.rsmod.game.entity.Player

/**
 * Destinations other modules lock (a quest's unlock: the digsite pendant's Fossil Island needs Bone
 * Voyage). A locked destination is left out of the Rub menu, and its direct sub-op (Rub > label)
 * gives the gate's message instead of teleporting. Safe to register from several scripts.
 */
public object JewelleryGates {
    /** Returns null when [Player] may go, else the message to show. */
    public fun interface Gate {
        public fun blocked(player: Player): String?
    }

    private val gates = HashMap<Pair<String, String>, MutableList<Gate>>()

    /** Locks [family]'s destination [label] (as in jewellery.tsv) behind [gate]. */
    public fun register(family: String, label: String, gate: Gate) {
        gates.getOrPut(family to label.lowercase()) { ArrayList() } += gate
    }

    /** The first gate's message for [family]'s [label], or null when it is open to [player]. */
    public fun blocked(player: Player, family: String, label: String): String? =
        gates[family to label.lowercase()]?.firstNotNullOfOrNull { it.blocked(player) }
}
