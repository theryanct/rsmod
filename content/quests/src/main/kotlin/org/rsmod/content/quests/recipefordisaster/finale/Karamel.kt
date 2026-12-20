package org.rsmod.content.quests.recipefordisaster.finale

import jakarta.inject.Inject
import org.rsmod.api.config.refs.queues
import org.rsmod.api.script.onNpcQueue
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/** Karamel, the finale's third boss. Her fight is content/bosses/specs/karamel.toml. */
class Karamel
@Inject
constructor(private val fight: QuestBossFight, private val deaths: FinaleDeaths) : PluginScript() {
    override fun ScriptContext.startup() {
        fight.start(this, "karamel")
        onNpcQueue(RfdFinaleNpcs.karamel, queues.death) { deaths.die(this, FinaleLoot.karamel) }
    }
}
