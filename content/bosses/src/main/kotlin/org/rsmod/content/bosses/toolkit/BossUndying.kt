package org.rsmod.content.bosses.toolkit

import org.rsmod.api.config.refs.queues
import org.rsmod.game.entity.Npc

/**
 * A spec's `[npc] undying` (SCHEMA.md): no blow kills him. Each blow that lands is undone as it lands (the toolkit's hit
 * hook, after the hitsplat), so he is back at full hitpoints and never dies; his own code says when he leaves. Every
 * hit is dealt in full: the damage, and so the experience, is never cut short by his health running out.
 */
public object BossUndying {
    /** After a blow on [npc]: full hitpoints again, and no death queued by a blow that took the last of them. */
    public fun undo(npc: Npc) {
        npc.hitpoints = npc.baseHitpointsLvl
        npc.clearQueue(queues.death)
    }
}
