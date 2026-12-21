package org.rsmod.content.bosses.toolkit

import jakarta.inject.Inject
import jakarta.inject.Provider
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/** Starts each `quest_boss` that says `starts_itself` (SCHEMA.md): nothing in its fight is the quest's. */
public class SelfStartingBosses @Inject constructor(private val fights: Provider<QuestBossFight>) : PluginScript() {
    override fun ScriptContext.startup() {
        for (spec in BossSpecLoader.loadQuestBosses()) {
            if (spec.startsItself) fights.get().startItself(this, spec.key)
        }
    }
}
