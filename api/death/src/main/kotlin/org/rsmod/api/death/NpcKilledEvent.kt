package org.rsmod.api.death

import org.rsmod.events.UnboundEvent
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player

/**
 * Published when [npc] dies from combat and [hero] is the player credited with the kill (the one
 * who receives its drops, if it has any: NpcDeath.deathWithDrops and deathNoDrops both publish it).
 * Used by content such as Slayer and the diaries to count kills.
 */
public class NpcKilledEvent(public val npc: Npc, public val hero: Player) : UnboundEvent
