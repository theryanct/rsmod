package org.rsmod.content.bosses.toolkit

import org.rsmod.api.config.refs.queues
import org.rsmod.api.script.onNpcHit
import org.rsmod.game.entity.Npc
import org.rsmod.game.hit.Hit
import org.rsmod.game.type.npc.NpcType
import org.rsmod.plugin.scripts.ScriptContext

/**
 * `gives_up_at` (SCHEMA.md): a blow that leaves the boss with [at] hitpoints or fewer ends the fight. He gets all his
 * hitpoints back, his death is called off and he stops attacking. [givesUp] is asked first, while he still has what the
 * blow left him: the quest learns who struck it, and answers false for a blow it lets count as an ordinary one.
 */
public object BossGivesUp {
    public fun start(script: ScriptContext, type: NpcType, at: Int, givesUp: (Npc, Hit) -> Boolean) {
        script.onNpcHit(type) {
            if (npc.hitpoints > at || hit.damage <= 0 || !givesUp(npc, hit)) return@onNpcHit
            npc.hitpoints = npc.baseHitpointsLvl
            npc.clearQueue(queues.death)
            npc.clearQueue(queues.com_retaliate_player)
            npc.clearHeroPoints()
            npc.defaultMode()
        }
    }
}
