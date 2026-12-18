package org.rsmod.content.quests.framework

import org.rsmod.content.generic.locs.transports.TransportQuests
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Registers every built quest with generic-locs' [TransportQuests], so the quest gates of
 * `loc_transports_gated.tsv` (Shortest Path's quest names; tools/travel/transports_to_tsv.py keeps
 * only built quests' names) read the quest through its [QuestDef]: `quest:` rows need
 * [isQuestComplete]'s end state, `stage:` rows compare [questState] (the real OSRS values,
 * tools/quest-check/real_state_values.py).
 */
public class TransportQuestGatesScript : PluginScript() {
    override fun ScriptContext.startup() {
        install()
    }

    public companion object {
        public fun install() {
            for (quest in BuiltQuests.all) {
                TransportQuests.register(quest.name, quest.complete) { player -> player.questState(quest) }
            }
        }
    }
}
