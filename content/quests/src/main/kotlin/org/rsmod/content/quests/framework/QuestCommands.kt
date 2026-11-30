package org.rsmod.content.quests.framework

import jakarta.inject.Inject
import org.rsmod.api.config.refs.modlevels
import org.rsmod.api.invtx.invAddOrDrop
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.stat.statAdvance
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onCommand
import org.rsmod.api.type.symbols.name.NameMapping
import org.rsmod.game.cheat.Cheat
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Admin quest commands (Ryan's request):
 * - `::questcomplete <quest|all> [norewards]` sets each matched [BuiltQuests] quest to its end
 *   state, adds its quest points and (unless `norewards`) grants the rewards its [QuestDef.rewards]
 *   lines describe: "N <Skill> XP" and item lines with a row in reward_line_objs.tsv (the explicit obj
 *   each grants: "8 Law runes" -> lawrune; never a display-name lookup, see [QuestRewardLines]).
 *   Lines that aren't one of those (unlocks, kitten colours, ...) are listed. Items
 *   the quest hands out mid-quest and lists with [QuestRewards.keepItems] are granted too, unless
 *   the player already owns them (inventory, worn or bank). A
 *   single quest then shows the real quest complete scroll and chat line; `all` only a summary.
 * - `::questreset <quest>` sets it back to unstarted (taking its quest points back if it was
 *   complete). Quest-specific server progress varps are left as they are.
 * - `::queststate <quest>` shows the current state.
 *
 * Names match loosely: case, spaces and punctuation are ignored, and a unique prefix or
 * substring is enough ("cooks", "dragonslayer", "rune myst"). Only built quests can be set: the
 * cache's other quest rows don't say which var holds their progress. The quest tab updates from
 * the varps as they change.
 */
public class QuestCommands
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val protectedAccess: ProtectedAccessLauncher,
    private val names: NameMapping,
) : PluginScript() {
    override fun ScriptContext.startup() {
        command("questcomplete", "Complete quests: ::questcomplete name|all [norewards]") {
            complete(this)
        }
        command("questreset", "Reset a quest to unstarted: ::questreset name") { reset(this) }
        command("queststate", "Show a quest's state: ::queststate name") { state(this) }
        command("questaudit", "Dump every quest's binds to .data/logs/quest-manifest.tsv") {
            val out = QuestAudit.dump()
            player.mes("Quest audit: ${QuestAudit.binds().size} binds -> $out")
        }
    }

    private fun ScriptContext.command(name: String, desc: String, action: Cheat.() -> Unit) {
        onCommand(name) {
            this.modLevel = modlevels.admin
            this.desc = desc
            this.cheat(action)
        }
    }

    private fun complete(cheat: Cheat) {
        val player = cheat.player
        val args = cheat.args.filter { !it.equals(NO_REWARDS, ignoreCase = true) }
        val rewards = cheat.args.none { it.equals(NO_REWARDS, ignoreCase = true) }
        val query = args.joinToString(" ")
        val quests =
            if (query.equals("all", ignoreCase = true)) {
                BuiltQuests.all
            } else {
                listOfNotNull(find(player, query))
            }
        var done = 0
        for (quest in quests) {
            if (!player.grantQuest(quest)) {
                if (quests.size == 1) player.mes("${quest.name} is already complete.")
                continue
            }
            done++
            val hooked = rewards && QuestRewards.has(quest)
            if (rewards && !hooked) grantRewards(player, quest)
            if (quests.size == 1) {
                // A single quest grants through its real reward hook (if it has one) and shows the
                // real scroll and chat line; `all` stays a summary.
                val shown =
                    protectedAccess.launch(player) {
                        if (hooked) with(QuestRewards) { grant(quest) }
                        if (rewards) with(QuestRewards) { grantKept(quest, objRepo) }
                        showQuestComplete(quest)
                    }
                if (!shown) {
                    if (hooked) player.mes("${quest.name}: you're busy, so its rewards weren't granted.")
                    else player.mes("Completed ${quest.name} (scroll skipped: you're busy).")
                }
                return
            }
            val kept = rewards && QuestRewards.keptItems(quest).isNotEmpty()
            if (hooked || kept) {
                val granted =
                    protectedAccess.launch(player) {
                        with(QuestRewards) {
                            if (hooked) grant(quest)
                            if (kept) grantKept(quest, objRepo)
                        }
                    }
                if (!granted) player.mes("${quest.name}: you're busy, so its rewards weren't granted.")
            }
        }
        if (quests.isNotEmpty()) {
            player.mes("Completed $done quest(s)${if (rewards) "" else " (no rewards)"}.")
        }
    }

    private fun reset(cheat: Cheat) {
        val player = cheat.player
        val quest = find(player, cheat.args.joinToString(" ")) ?: return
        player.setQuestState(quest, 0)
        player.syncQuestPoints()
        player.mes("${quest.name} has been reset.")
    }

    private fun state(cheat: Cheat) {
        val player = cheat.player
        val quest = find(player, cheat.args.joinToString(" ")) ?: return
        val state = player.questState(quest)
        val status =
            when {
                state == 0 -> "not started"
                state >= quest.complete -> "complete"
                else -> "in progress"
            }
        player.mes("${quest.name}: state $state of ${quest.complete} ($status).")
    }

    /** The one built quest [query] names, or null (and a message listing the candidates). */
    private fun find(player: Player, query: String): QuestDef? {
        val key = normalise(query)
        if (key.isEmpty()) {
            player.mes("Name a quest, e.g. ::queststate cooks assistant")
            return null
        }
        val all = BuiltQuests.all
        val exact = all.filter { normalise(it.name) == key }
        val matches =
            exact.ifEmpty { all.filter { normalise(it.name).startsWith(key) } }
                .ifEmpty { all.filter { key in normalise(it.name) } }
        return when (matches.size) {
            1 -> matches.single()
            0 -> {
                player.mes("No built quest matches \"$query\".")
                null
            }
            else -> {
                player.mes("\"$query\" matches: ${matches.joinToString { it.name }}")
                null
            }
        }
    }

    private fun grantRewards(player: Player, quest: QuestDef) {
        val skipped = mutableListOf<String>()
        for (line in quest.rewards) {
            if (!grantLine(player, line)) skipped += line
        }
        if (skipped.isNotEmpty()) {
            player.mes("${quest.name}: not granted: ${skipped.joinToString()}")
        }
    }

    private fun grantLine(player: Player, line: String): Boolean =
        when (val reward = QuestRewardLines.parse(line, objTypes, names.objs)) {
            is QuestRewardLines.Reward.Xp -> {
                player.statAdvance(reward.stat, reward.amount.toDouble())
                true
            }
            is QuestRewardLines.Reward.Item -> {
                player.invAddOrDrop(objRepo, reward.obj, reward.count)
                true
            }
            null -> false
        }

    private fun normalise(text: String): String =
        text.lowercase().filter { it.isLetterOrDigit() }

    private companion object {
        const val NO_REWARDS = "norewards"
    }
}
