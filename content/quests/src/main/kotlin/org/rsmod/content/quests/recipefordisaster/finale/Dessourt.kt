package org.rsmod.content.quests.recipefordisaster.finale

import jakarta.inject.Inject
import org.rsmod.api.config.refs.queues
import org.rsmod.api.script.onNpcQueue
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/** Dessourt, the finale's fourth boss. His fight is content/bosses/specs/dessourt.toml. */
class Dessourt
@Inject
constructor(private val fight: QuestBossFight, private val deaths: FinaleDeaths) : PluginScript() {
    override fun ScriptContext.startup() {
        fight.start(this, "dessourt")
        onNpcQueue(RfdFinaleNpcs.dessourt, queues.death) { deaths.die(this, FinaleLoot.dessourt) }
    }
}
