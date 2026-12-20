package org.rsmod.content.quests.recipefordisaster.finale

import jakarta.inject.Inject
import org.rsmod.api.config.refs.queues
import org.rsmod.api.script.onNpcQueue
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Culinaromancer himself, the finale's last boss. His fight is content/bosses/specs/culinaromancer.toml.
 *
 * Wiki, about his cake: "you are unable to pick it up". It falls as the last scene opens, and whatever ends
 * that scene takes the player out of the arena.
 */
class CulinaromancerFight
@Inject
constructor(private val fight: QuestBossFight, private val deaths: FinaleDeaths) : PluginScript() {
    override fun ScriptContext.startup() {
        fight.start(this, "culinaromancer")
        onNpcQueue(RfdFinaleNpcs.culinaromancer, queues.death) { deaths.die(this, FinaleLoot.culinaromancer) }
    }
}
