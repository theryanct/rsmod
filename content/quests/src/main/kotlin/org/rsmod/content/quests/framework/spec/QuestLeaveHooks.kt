package org.rsmod.content.quests.framework.spec

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import java.util.concurrent.ConcurrentHashMap
import org.rsmod.api.death.PlayerDeath
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Player
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * `[quest.leave_hooks]` (QUEST_SCHEMA.md): each spec's clean-up hooks, bound by [QuestSpecRunner.bind], run as a player
 * in the stages a hook states logs out, logs in (after a restart nothing of a sitting is left) or dies.
 *
 * A hook only cleans up. It is a plain call, so it can't hold or delay a logout, a login or a respawn. A hook that
 * throws is logged and the rest still run. A hook that changes its quest's stage gets the stage put back.
 */
public object QuestLeaveHooks {
    public enum class Moment {
        Logout,
        Login,
        Death,
    }

    /** One bound hook: [applies] is its stated stages, [block] the hook. */
    public class Entry(
        public val quest: QuestDef,
        public val name: String,
        public val applies: (Player) -> Boolean,
        public val block: (Player, Moment) -> Unit,
    )

    private val logger = InlineLogger()

    // One per quest and hook name: a later bind (a new world in tests) replaces the last.
    private val entries = ConcurrentHashMap<String, Entry>()

    public fun register(entry: Entry) {
        entries["${entry.quest.name}/${entry.name}"] = entry
    }

    /** Takes [quest]'s hook [name] away and returns it, if registered (tests). */
    public fun remove(quest: QuestDef, name: String): Entry? = entries.remove("${quest.name}/$name")

    /** The hooks registered for [quest] (tests). */
    public fun registered(quest: QuestDef): List<String> = entries.values.filter { it.quest.name == quest.name }.map { it.name }

    /**
     * Runs every hook whose stages [player] is in. Never throws, an Error included: a death's stat restore and a
     * logout's save run after it.
     */
    public fun fire(player: Player, moment: Moment) {
        for (entry in entries.values) {
            try {
                fireOne(entry, player, moment)
            } catch (t: Throwable) {
                logger.error(t) { "${entry.quest.name}: leave hook '${entry.name}' failed on $moment for ${player.username}" }
            }
        }
    }

    private fun fireOne(entry: Entry, player: Player, moment: Moment) {
        val before = player.questState(entry.quest)
        try {
            if (entry.applies(player)) entry.block(player, moment)
        } finally {
            if (player.questState(entry.quest) != before) {
                logger.error { "${entry.quest.name}: leave hook '${entry.name}' changed the stage on $moment: put back to $before" }
                player.setQuestState(entry.quest, before)
            }
        }
    }
}

/** Runs [QuestLeaveHooks] on a logout, a login and a death. */
public class QuestLeaveHooksScript @Inject constructor(private val playerDeath: PlayerDeath) : PluginScript() {
    override fun ScriptContext.startup() {
        onPlayerLogout { QuestLeaveHooks.fire(player, QuestLeaveHooks.Moment.Logout) }
        onPlayerLogin { QuestLeaveHooks.fire(player, QuestLeaveHooks.Moment.Login) }
        playerDeath.registerReset { player -> QuestLeaveHooks.fire(player, QuestLeaveHooks.Moment.Death) }
    }
}
