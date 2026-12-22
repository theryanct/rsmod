package org.rsmod.api.death

import org.rsmod.events.UnboundEvent
import org.rsmod.game.entity.Npc

/**
 * Published when [npc] has respawned and its respawn reset is done (NpcDeathScript: transmog, queues, vars, stats), so
 * a listener's change to it stays, whatever order the scripts started in. NpcStateEvents.Respawn comes before that
 * reset, or after it, by script order.
 */
public class NpcRespawnedEvent(public val npc: Npc) : UnboundEvent
