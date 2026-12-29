package org.rsmod.api.npc.events

import org.rsmod.events.UnboundEvent
import org.rsmod.game.entity.Npc

public class NpcPoisonEvents {
    /**
     * A source outside weapon poison poisons [npc] at [damage] (an enchanted emerald bolt's Magical Poison,
     * rsmod-backlog#1453). [sourceUid]: the poisoner's packed player uid, 0 for none. The weapon poison script
     * (generic-poison) applies it through the npc's poison immunity; with nobody listening nothing is poisoned.
     */
    public data class Inflict(public val npc: Npc, public val damage: Int, public val sourceUid: Int) : UnboundEvent
}
