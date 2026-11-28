package org.rsmod.content.quests.framework

import java.util.concurrent.ConcurrentHashMap
import org.rsmod.api.player.protect.ProtectedAccess

/**
 * A quest's completion rewards in one place, so the real ending and `::questcomplete <quest>`
 * grant exactly the same things (items, xp, unlocks, varbits, music tracks...). Grants are plain
 * (non-suspending) calls: items, xp, varbits.
 *
 * A quest registers its grant from `startup()` (where its injected repos are available):
 * ```
 * QuestRewards.register(PIRATES_TREASURE) {
 *     invAddOrDrop(objRepo, PirateObjs.casket)
 *     statAdvance(stats.cooking, 800.0 * xpMods.get(player, stats.cooking))
 * }
 * ```
 * and its ending calls [completeQuest] without granting inline: [completeQuest] runs the grant
 * right after setting the end state (before the scroll). `::questcomplete` runs the same grant;
 * quests without one fall back to parsing their [QuestDef.rewards] lines.
 */
public object QuestRewards {
    private val grants = ConcurrentHashMap<String, ProtectedAccess.() -> Unit>()

    public fun register(quest: QuestDef, grant: ProtectedAccess.() -> Unit) {
        grants[quest.name] = grant
    }

    public fun has(quest: QuestDef): Boolean = grants.containsKey(quest.name)

    /** Runs [quest]'s registered grant; `false` if it has none. */
    public fun ProtectedAccess.grant(quest: QuestDef): Boolean {
        val grant = grants[quest.name] ?: return false
        grant()
        return true
    }
}
