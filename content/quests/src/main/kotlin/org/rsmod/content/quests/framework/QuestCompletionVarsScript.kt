package org.rsmod.content.quests.framework

import org.rsmod.api.script.onPlayerLogin
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Login fix-up for [QuestDef.completionVars] (Ryan 2026-11-29: Elena hidden after a
 * `::questcomplete` Plague City, no Flex emote after `::questcomplete Below Ice Mountain`): every
 * completed built quest gets its completion vars raised, so players who completed a quest before
 * a var was declared (or through a path that skipped the step) are fixed on their next login. A
 * no-op once the vars hold their post-quest values; never lowers a var a sequel moved on.
 */
public class QuestCompletionVarsScript : PluginScript() {
    override fun ScriptContext.startup() {
        onPlayerLogin {
            for (quest in BuiltQuests.all) {
                if (quest.completionVars.isNotEmpty() && player.isQuestComplete(quest)) {
                    player.applyCompletionVars(quest)
                }
            }
        }
    }
}
