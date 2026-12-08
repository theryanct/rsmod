package org.rsmod.api.combat

import java.util.concurrent.ConcurrentHashMap

/**
 * Npcs that fly out of melee reach (OSRS Wiki: Kree'arra, his bodyguards and the Armadylean
 * aviansies "cannot be attacked with Melee, except when using Halberds or Salamanders"). A player's
 * melee attack on one is refused unless their weapon is a halberd or a salamander. Keyed by npc
 * internal name, with the message the player gets; content registers its npcs at startup
 * (re-registering replaces).
 */
public object NpcMeleeImmunity {
    private val messages = ConcurrentHashMap<String, String>()

    public fun register(npc: String, message: String) {
        messages[npc] = message
    }

    /** The refusal message when [npcName] can't be meleed, else null. */
    public fun message(npcName: String?): String? = npcName?.let { messages[it] }
}
