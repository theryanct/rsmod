package org.rsmod.content.quests.framework

import jakarta.inject.Inject
import org.rsmod.api.config.refs.modlevels
import org.rsmod.api.player.music.MusicUnlocks
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.script.onCommand
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.game.entity.Player
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Quest music (Ryan 2026-11-28): completing a quest unlocks the tracks the cache ties to it
 * ([completeQuest] calls [MusicUnlocks.unlockQuestTracks]); at login, already-completed quests
 * backfill their tracks (retroactive, a no-op once unlocked). `::questcomplete <quest|all>`
 * completes quests through the same [completeQuest] hook.
 */
public class QuestMusicScript
@Inject
constructor(private val protectedAccess: ProtectedAccessLauncher) : PluginScript() {
    override fun ScriptContext.startup() {
        onPlayerLogin { player.backfillQuestTracks() }
        onCommand("questcomplete") {
            modLevel = modlevels.admin
            desc = "Complete a quest (or 'all') through the normal completion hook"
            invalidArgs = "Use as ::questcomplete quest_name (or all)"
            cheat {
                val query = args.joinToString(" ").trim()
                if (query.isEmpty()) {
                    player.mes("Use as ::questcomplete quest_name (or all)")
                    return@cheat
                }
                player.completeQuests(query)
            }
        }
    }

    private fun Player.backfillQuestTracks() {
        for (quest in QuestDef.all) {
            if (isQuestComplete(quest)) MusicUnlocks.unlockQuestTracks(this, quest.name)
        }
    }

    private fun Player.completeQuests(query: String) {
        val quests =
            if (query.equals("all", ignoreCase = true)) {
                QuestDef.all.filterNot { isQuestComplete(it) }
            } else {
                listOfNotNull(findQuest(query))
            }
        if (quests.isEmpty()) {
            mes("No incomplete quest matches '$query'.")
            return
        }
        protectedAccess.launch(this, busyText = "You're busy right now.") {
            for (quest in quests) completeQuest(quest)
            mes("Completed ${quests.size} quest${if (quests.size == 1) "" else "s"}.")
        }
    }

    private fun findQuest(query: String): QuestDef? {
        val key = query.lowercase().filter { it.isLetterOrDigit() }
        val all = QuestDef.all
        return all.firstOrNull { it.name.lowercase().filter(Char::isLetterOrDigit) == key }
            ?: all.firstOrNull { it.name.lowercase().filter(Char::isLetterOrDigit).contains(key) }
    }
}
