package org.rsmod.api.combat.scripts

import jakarta.inject.Inject
import org.rsmod.api.combat.BoltEffects
import org.rsmod.api.npc.events.NpcHitEvents
import org.rsmod.api.player.events.PlayerHitEvents
import org.rsmod.api.script.onEvent
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.Hit
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Hands every landed player hit to [BoltEffects.landed], with the hitpoints it really took: an enchanted onyx bolt's
 * heal is 25% of the damage dealt (rsmod-backlog#1453). An npc's hit is applied whole (cut to its hitpoints before);
 * a player's carries its own [PlayerHitEvents.AnyImpact.dealt].
 */
public class BoltEffectsScript
@Inject
constructor(private val bolts: BoltEffects, private val players: PlayerList) : PluginScript() {
    override fun ScriptContext.startup() {
        onEvent<NpcHitEvents.AnyImpact> { landed(npc, hit, hit.damage) }
        onEvent<PlayerHitEvents.AnyImpact> { landed(player, hit, dealt) }
    }

    private fun landed(target: PathingEntity, hit: Hit, dealt: Int) {
        if (!hit.isFromPlayer) return
        val source = hit.resolvePlayerSource(players) ?: return
        bolts.landed(source, target, hit, dealt)
    }
}
