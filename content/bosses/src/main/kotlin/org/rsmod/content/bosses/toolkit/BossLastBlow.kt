package org.rsmod.content.bosses.toolkit

import org.rsmod.api.config.refs.queues
import org.rsmod.api.script.onNpcHit
import org.rsmod.game.entity.Npc
import org.rsmod.game.hit.Hit
import org.rsmod.game.type.npc.NpcType
import org.rsmod.plugin.scripts.ScriptContext

/**
 * A spec's `last_blow_back_to`: only the right kind of blow kills him, and any other that would have leaves him with that
 * many hitpoints. Decided as the blow lands, not when it is made (`onModifyNpcHit`): by then another hit may have landed.
 */
public object BossLastBlow {
    public fun start(script: ScriptContext, type: NpcType, backTo: Int, kills: (Npc, Hit) -> Boolean) {
        script.onNpcHit(type) {
            // A hit of 0 lands on one who is dying already: the blow that did it was judged.
            if (npc.hitpoints > 0 || hit.damage <= 0 || kills(npc, hit)) return@onNpcHit
            npc.hitpoints = backTo
            npc.clearQueue(queues.death)
        }
    }
}
