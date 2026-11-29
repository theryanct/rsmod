package org.rsmod.content.quests.framework

import org.rsmod.api.player.music.MusicUnlocks
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.game.entity.Player
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Quest music (Ryan 2026-11-28): completing a quest unlocks the tracks the cache ties to it
 * ([grantQuest] calls [MusicUnlocks.unlockQuestTracks], so completeQuest and `::questcomplete`
 * both do). At login, quests completed before this shipped backfill their tracks (retroactive; a
 * no-op once unlocked).
 */
public class QuestMusicScript : PluginScript() {
    override fun ScriptContext.startup() {
        onPlayerLogin { player.backfillQuestTracks() }
    }

    private fun Player.backfillQuestTracks() {
        for (quest in BuiltQuests.all) {
            if (isQuestComplete(quest)) MusicUnlocks.unlockQuestTracks(this, quest.name)
        }
    }
}
