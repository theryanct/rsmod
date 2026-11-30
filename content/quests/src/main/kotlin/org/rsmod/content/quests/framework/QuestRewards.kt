package org.rsmod.content.quests.framework

import java.util.concurrent.ConcurrentHashMap
import org.rsmod.api.invtx.invAddOrDrop
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.game.type.obj.ObjType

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
 *
 * Items a quest hands out mid-quest that the player keeps afterwards (Silverlight, the Dramen
 * staff, ...) are not completion rewards, so the real ending doesn't grant them; a quest lists
 * them with [keepItems] and only `::questcomplete` grants them ([grantKept]), each only if the
 * player doesn't already own it (inventory, worn or bank). Ryan 2026-11-29.
 */
public object QuestRewards {
    private val grants = ConcurrentHashMap<String, ProtectedAccess.() -> Unit>()
    private val kept = ConcurrentHashMap<String, List<KeptItem>>()

    /**
     * An item the player keeps after [quest] (got mid-quest). [count] is topped up to (a player
     * owning fewer gets the rest); [always] grants the full count regardless (currency such as a
     * coin bounty, which can't be told apart from other coins).
     */
    public data class KeptItem(val obj: ObjType, val count: Int = 1, val always: Boolean = false)

    public fun register(quest: QuestDef, grant: ProtectedAccess.() -> Unit) {
        grants[quest.name] = grant
    }

    public fun has(quest: QuestDef): Boolean = grants.containsKey(quest.name)

    /** Registers the items `::questcomplete` gives for [quest] besides its completion grant. */
    public fun keepItems(quest: QuestDef, vararg items: KeptItem) {
        kept[quest.name] = items.toList()
    }

    public fun keptItems(quest: QuestDef): List<KeptItem> = kept[quest.name].orEmpty()

    /** How many of [obj] the player owns: inventory, worn and bank. */
    public fun ProtectedAccess.owned(obj: ObjType): Int =
        invTotal(inv, obj) + invTotal(worn, obj) + invTotal(bank, obj)

    /**
     * Grants [quest]'s [keptItems] the player doesn't already own (`::questcomplete` only; the
     * real playthrough handed them out mid-quest). Returns the items granted.
     */
    public fun ProtectedAccess.grantKept(quest: QuestDef, objRepo: ObjRepository): List<KeptItem> {
        val granted = ArrayList<KeptItem>()
        for (item in keptItems(quest)) {
            val missing = if (item.always) item.count else item.count - owned(item.obj)
            if (missing <= 0) continue
            invAddOrDrop(objRepo, item.obj, missing)
            granted += item.copy(count = missing)
        }
        return granted
    }

    /** Runs [quest]'s registered grant; `false` if it has none. */
    public fun ProtectedAccess.grant(quest: QuestDef): Boolean {
        val grant = grants[quest.name] ?: return false
        grant()
        return true
    }
}
