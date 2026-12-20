package org.rsmod.content.quests.recipefordisaster.finale

import jakarta.inject.Inject
import org.rsmod.api.config.refs.queues
import org.rsmod.api.script.onNpcQueue
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Gelatinnoth Mother, the finale's fifth boss. Her fight, with what hurts each colour, is
 * content/bosses/specs/gelatinnoth_mother.toml.
 */
class GelatinnothMother
@Inject
constructor(
    private val fight: QuestBossFight,
    private val deaths: FinaleDeaths,
    private val owner: FinaleOwner,
) : PluginScript() {
    override fun ScriptContext.startup() {
        fight.start(this, "gelatinnoth_mother", onHit = owner::refuse)
        for (form in RfdFinaleNpcs.mother_forms) onNpcQueue(form, queues.death) { deaths.die(this, FinaleLoot.mother) }
    }
}
