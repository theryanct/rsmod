package org.rsmod.content.interfaces.collection

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.varps
import org.rsmod.api.death.BossRewards
import org.rsmod.api.death.KillCounts
import org.rsmod.api.death.NpcDropsEvent
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.events.CollectionLogObtained
import org.rsmod.api.player.output.GameplayLog
import org.rsmod.api.player.output.UpdateInventory
import org.rsmod.api.player.output.VarpSync
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.output.runClientScript
import org.rsmod.api.player.ui.ifOpenOverlay
import org.rsmod.api.player.ui.ifSetEvents
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.player.vars.resyncVar
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onIfOpen
import org.rsmod.api.script.onIfOverlayButton
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.shops.ShopBoughtEvent
import org.rsmod.events.EventBus
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.Inventory
import org.rsmod.game.type.enums.EnumTypeList
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.type.inv.InvTypeList
import org.rsmod.game.type.npc.NpcTypeBuilder
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.struct.StructTypeList
import org.rsmod.game.type.util.UncheckedType
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

private val logger = InlineLogger()

/**
 * The collection log (rev 243 `collection`, opened from the journal's Summary tab).
 *
 * - Recording: npc drops ([NpcDropsEvent]) and other sources ([CollectionLogObtained]) add to
 *   [Player.collectionLog]; the first of an obj gives the "New item added..." message. Kills
 *   ([NpcKilledEvent]) count by npc name.
 * - Drawing: tab and category clicks send the page's obtained objs in inv `collection_transmit`,
 *   its kill-count lines in `collection_category_count{,2,3}` (each the sum of its npcs' kills,
 *   `kill_counts.tsv`: Barrows = the six brothers), then run client script collection_draw (7797)
 *   with the tab's list components, the tab struct and the selected category.
 * - Counts: the totals varps (`collection_count*`, also shown on the Summary tab) and each
 *   category's "completed" varbit are recomputed from the log; they are not saved separately.
 *
 * - Shops: every shop purchase ([ShopBoughtEvent], free reward shops included) records the obj
 *   (Ryan 2026-12-07: Murphy's angler outfit never reached the log).
 * - Login sync (Ryan): any UNTRADEABLE logged obj the player owns (inventory, worn, bank and every
 *   other saved inv such as the POH costume room) but hasn't logged is added, the count raised to
 *   what they own (never added on top, so relogs change nothing), with the normal unlock
 *   notification for each, a few ticks after login so the client is ready. Grand Exchange
 *   tradeables are never granted: owning one doesn't prove it was the player's own drop (Ryan
 *   2026-12-07: b166 logged GE-bought wards). Each grant is a `CLOG` line in gameplay.log.
 * - One-time cleanup ([SYNC_TRADEABLES], varp `clog_sync_cleanup`): removes the tradeables b166's
 *   sync added to Ryan's log, before the first sync of this build. Stage 2 of the same varp: the
 *   one-time grant of Ryan's pre-fix Barrows chest ([BARROWS_GRANT]).
 * - Rewards outside the npc drop pipeline (chests, reward npcs, custom drops) publish
 *   [CollectionLogObtained], e.g. via ProtectedAccess.invAddOrDropLogged.
 * - Unlock notification: All Settings varbit option_collection_new_item, bit 0 chat and bit 1
 *   popup. 0 (the default) sends the chat line (manager/Ryan 2026-12-07: keep today's message; the
 *   client-side toggle doesn't reach the server yet); the popup also comes with the ::features
 *   "Collection log popup" toggle. Popups queue, one every [POPUP_GAP] ticks.
 *
 * Not recorded yet: search and the overview interface.
 */
class CollectionLogScript
@Inject
constructor(
    private val enumTypes: EnumTypeList,
    private val structTypes: StructTypeList,
    private val objTypes: ObjTypeList,
    private val invTypes: InvTypeList,
    private val varBitTypes: VarBitTypeList,
    private val events: EventBus,
    private val clock: MapClock,
    private val npcTypes: NpcTypeList,
) : PluginScript() {
    /** Login-sync unlocks and queued popups, by player uid (transient: a relog re-syncs). */
    private class Pending(val player: Player, var due: Int) {
        val chat = ArrayDeque<String>()
        val popups = ArrayDeque<String>()
    }

    private val pending = HashMap<Int, Pending>()

    // Lazy, not built in startup(): other scripts may inject their own (never started) instance.
    private val index by lazy { CollectionLogIndex.load(enumTypes, structTypes) }

    /** Category struct -> kill-count varp -> npc names (lowercase) whose kills are summed. */
    private val killCountLines by lazy { loadKillCountLines() }

    private val totals =
        listOf(
            varps.collection_count_bosses to varps.collection_count_bosses_max,
            varps.collection_count_raids to varps.collection_count_raids_max,
            varps.collection_count_clues to varps.collection_count_clues_max,
            varps.collection_count_minigames to varps.collection_count_minigames_max,
            varps.collection_count_other to varps.collection_count_other_max,
        )

    override fun ScriptContext.startup() {
        logger.info {
            "Collection log: ${index.tabs.sumOf { it.categories.size }} categories, " +
                "${index.allItems.size} items."
        }

        onPlayerLogin {
            player.cleanupSyncedTradeables()
            player.grantBarrowsChest()
            player.syncOwned()
            player.syncCounts()
        }
        onPlayerLogout { pending.remove(player.uid.packed) }
        onEvent<GameLifecycle.LateCycle> { flushPending() }
        onEvent<ShopBoughtEvent> { player.record(objTypes.uncert(obj).id, count) }
        onIfOpen(interfaces.collection) { player.openLog() }

        for ((slot, button) in CollectionLogComponents.tabs.withIndex()) {
            onIfOverlayButton(button) {
                if (op == IfButtonOp.Op1) {
                    player.drawPage(slot, 0)
                }
            }
        }
        for ((slot, list) in CollectionLogComponents.lists.withIndex()) {
            onIfOverlayButton(list) {
                if (op == IfButtonOp.Op1) {
                    player.drawPage(slot, comsub)
                }
            }
        }

        onEvent<NpcDropsEvent> {
            for ((type, count) in drops) {
                hero.record(objTypes.uncert(type).id, count)
            }
        }
        onEvent<CollectionLogObtained> { player.record(obj, count) }
        onEvent<NpcKilledEvent> {
            if (!BossRewards.eligible(npc) || !KillCounts.counted(npc)) return@onEvent
            val name = killName(npc)
            val kills = hero.collectionLog.kills
            kills[name] = (kills[name] ?: 0) + 1
        }
    }

    /**
     * The name [npc]'s kills count under, in lower case: its own, or for a multinpc base without one (the Blue Moon's
     * pmoon_boss_blue_moon, whose name is the cache's "null") its first named child's ("blue moon").
     */
    internal fun killName(npc: Npc): String {
        val type = npc.type
        if (type.name != NpcTypeBuilder.DEFAULT_NAME || type.multiNpc.isEmpty()) return type.name.lowercase()
        val child =
            type.multiNpc
                .map { it.toInt() and 0xFFFF }
                .firstNotNullOfOrNull { id -> npcTypes.types[id]?.name?.takeIf { it != NpcTypeBuilder.DEFAULT_NAME } }
        return (child ?: type.name).lowercase()
    }

    private fun Player.record(obj: Int, count: Int) {
        val id = index.countedId[obj] ?: return
        val obtained = collectionLog.obtained
        val previous = obtained[id] ?: 0
        obtained[id] = previous + count
        if (previous == 0) {
            val name = objTypes[id]?.name ?: return
            notifyUnlock(name, now = true)
            syncCounts()
        }
    }

    /**
     * Ryan's login sync: logs every logged obj the player owns but hasn't logged (count raised to
     * the amount owned, never added to), each with the normal unlock notification once the client
     * is ready.
     */
    internal fun Player.syncOwned(): List<String> {
        val owned = HashMap<Int, Int>()
        fun scan(objs: Iterable<InvObj?>) {
            for (obj in objs) {
                obj ?: continue
                val type = objTypes[obj.id] ?: continue
                val uncert = objTypes.uncert(type)
                // Grand Exchange tradeables can't be proven to be the player's own drops.
                if (uncert.stockmarket) continue
                val id = index.countedId[uncert.id] ?: continue
                owned[id] = (owned[id] ?: 0) + obj.count
            }
        }
        // `inv` and `worn` normally sit in invMap too: scan each inventory once (by identity).
        val invs = java.util.IdentityHashMap<Any, Unit>()
        for (saved in listOf(inv, worn) + invMap.values) {
            if (invs.put(saved, Unit) == null) scan(saved)
        }
        val obtained = collectionLog.obtained
        val added = ArrayList<String>()
        for ((id, count) in owned) {
            val previous = obtained[id] ?: 0
            if (count <= previous) continue
            obtained[id] = count
            GameplayLog.clog(this) { "sync grant obj=$id '${objTypes[id]?.name}' count $previous -> $count" }
            if (previous == 0) added += objTypes[id]?.name ?: continue
        }
        for (name in added) notifyUnlock(name, now = false)
        return added
    }

    /**
     * One-time: removes the tradeables b166's login sync wrongly logged for Ryan (the sync re-run
     * on his 20:35 save, before b166; list approved by the manager). Real drops of these were never
     * logged before b166's sync either, so the whole entry goes.
     */
    internal fun Player.cleanupSyncedTradeables(): List<Int> {
        if (vars[CollectionLogVarps.sync_cleanup] != 0) return emptyList()
        val removed = ArrayList<Int>()
        for (obj in SYNC_TRADEABLES) {
            val count = collectionLog.obtained.remove(obj) ?: continue
            removed += obj
            GameplayLog.clog(this) { "cleanup remove obj=$obj '${objTypes[obj]?.name}' count $count (b166 sync, tradeable)" }
        }
        VarPlayerIntMapSetter.set(this, CollectionLogVarps.sync_cleanup, 1)
        if (removed.isNotEmpty()) syncCounts()
        return removed
    }

    /**
     * One-time (varp `clog_sync_cleanup` stage 2): Ryan's 12-07 22:23 Barrows chest, looted before
     * the chest published to the log. Proven from his save's WAL: the 22:18:35 save had no Barrows
     * piece anywhere, the 22:23:41 save had exactly these in the bank, with no GE trade and no
     * ground pickup of them in between (only the chest at 22:23:15). Also his 22:11 LMS buys of
     * Deadman's chest/legs/cape: the shop then sold `deadman_*` (13317-13319, in his bank), not the
     * `br_deadman_*` objs the LMS page counts (manager 12-07: grant, don't make him re-buy). Other
     * accounts get nothing.
     */
    internal fun Player.grantBarrowsChest(): List<Int> {
        if (vars[CollectionLogVarps.sync_cleanup] >= 2) return emptyList()
        val granted = ArrayList<Int>()
        if (username.equals(BARROWS_GRANT_ACCOUNT, ignoreCase = true)) {
            for ((obj, count) in BARROWS_GRANT) {
                if (collectionLog.obtained.containsKey(obj)) continue
                record(obj, count)
                granted += obj
                GameplayLog.clog(this) { "grant obj=$obj '${objTypes[obj]?.name}' count $count (12-07 Barrows chest 22:23 / LMS buy 22:11, pre-fix)" }
            }
        }
        VarPlayerIntMapSetter.set(this, CollectionLogVarps.sync_cleanup, 2)
        return granted
    }

    /** One unlock: the chat line and/or the popup, per option_collection_new_item. */
    private fun Player.notifyUnlock(name: String, now: Boolean) {
        val option = vars[CollectionLogVarBits.option_new_item]
        val chat = option == 0 || option and CHAT_BIT != 0
        val popup = option and POPUP_BIT != 0 || isFeatureOn(Feature.CollectionLogPopup)
        val line = "New item added to your collection log: <col=ef1020>$name</col>"
        if (!chat && !popup) return
        val queue = pending.getOrPut(uid.packed) { Pending(this, clock.cycle + LOGIN_DELAY) }
        if (chat) {
            if (now && queue.chat.isEmpty()) mes(line) else queue.chat += line
        }
        if (popup) queue.popups += name
        if (now && queue.chat.isEmpty() && queue.popups.size == 1 && queue.due > clock.cycle) {
            queue.due = clock.cycle
        }
    }

    /** Sends due login-sync lines, and one queued popup per [POPUP_GAP] ticks. */
    private fun flushPending() {
        if (pending.isEmpty()) return
        val now = clock.cycle
        val done = ArrayList<Int>()
        for ((uid, queue) in pending) {
            if (now < queue.due) continue
            val player = queue.player
            while (queue.chat.isNotEmpty()) player.mes(queue.chat.removeFirst())
            val name = queue.popups.removeFirstOrNull()
            if (name != null) {
                player.popup(name)
                queue.due = now + POPUP_GAP
            }
            if (queue.chat.isEmpty() && queue.popups.isEmpty()) done += uid
        }
        for (uid in done) pending.remove(uid)
    }

    /** OSRS's toast: notification_display in the toplevel's notification slot, then its init. */
    private fun Player.popup(name: String) {
        ifOpenOverlay(CollectionLogInterfaces.notification, CollectionLogTargets.notifications, events)
        runClientScript(NOTIFICATION_INIT, "Collection log", "New item:<br><br><col=ffffff>$name</col>", -1)
    }

    private fun Player.openLog() {
        syncCounts()
        resyncCounts()
        for ((slot, list) in CollectionLogComponents.lists.withIndex()) {
            val size = index.tabs.getOrNull(slot)?.categories?.size ?: continue
            if (size > 0) {
                ifSetEvents(list, 0 until size, IfEvent.Op1)
            }
        }
        drawPage(0, 0)
    }

    @OptIn(UncheckedType::class)
    private fun Player.drawPage(slot: Int, categoryIndex: Int) {
        val tab = index.tabs.getOrNull(slot) ?: return
        val category = tab.categories.getOrNull(categoryIndex) ?: return

        val inv = Inventory.create(invTypes[CollectionLogInvs.transmit])
        val obtained = collectionLog.obtained
        var invSlot = 0
        for (id in category.items) {
            val count = obtained[id] ?: continue
            if (invSlot >= inv.size) {
                break
            }
            inv[invSlot++] = InvObj(id, count)
        }
        UpdateInventory.updateInvFull(this, inv)

        // Written straight to the client: collection_draw reads them as soon as it runs.
        val lines = killCountLines[category.struct].orEmpty()
        val kills = collectionLog.kills
        for (varp in CollectionLogVarps.kill_count_lines) {
            val count = lines[varp.id].orEmpty().sumOf { kills[it] ?: 0 }
            VarpSync.writeVarp(this, varp, count)
        }

        val (layer, background, text, scrollbar) = tab.components
        runClientScript(
            COLLECTION_DRAW,
            tab.slot,
            layer,
            background,
            text,
            scrollbar,
            tab.struct,
            categoryIndex,
        )
    }

    /** Recomputes the totals varps and the category "completed" varbits from the log. */
    private fun Player.syncCounts() {
        val obtained = collectionLog.obtained
        fun Set<Int>.obtainedCount(): Int = count { (obtained[it] ?: 0) > 0 }

        val logged = index.allItems.obtainedCount()
        VarPlayerIntMapSetter.set(this, varps.collection_count, logged)
        VarPlayerIntMapSetter.set(this, CollectionLogVarps.count_highscores, logged)
        VarPlayerIntMapSetter.set(this, varps.collection_count_max, index.allItems.size)
        for ((slot, varpPair) in totals.withIndex()) {
            val tab = index.tabs.getOrNull(slot) ?: continue
            VarPlayerIntMapSetter.set(this, varpPair.first, tab.items.obtainedCount())
            VarPlayerIntMapSetter.set(this, varpPair.second, tab.items.size)
        }
        for (tab in index.tabs) {
            for (category in tab.categories) {
                val varbit = varBitTypes[category.completedVarbit ?: continue] ?: continue
                val complete = category.items.all { (obtained[it] ?: 0) > 0 }
                VarPlayerIntMapSetter.set(this, varbit, if (complete) 1 else 0)
            }
        }
    }

    /** Login sets vars before the client is ready; re-send them when the log opens. */
    private fun Player.resyncCounts() {
        resyncVar(varps.collection_count)
        resyncVar(varps.collection_count_max)
        resyncVar(CollectionLogVarps.count_highscores)
        for ((count, max) in totals) {
            resyncVar(count)
            resyncVar(max)
        }
        val completedVarps =
            index.tabs
                .flatMap { it.categories }
                .mapNotNull { category -> category.completedVarbit?.let { varBitTypes[it] } }
                .map { it.baseVar }
                .distinct()
        for (varp in completedVarps) {
            resyncVar(varp)
        }
    }

    private fun loadKillCountLines(): Map<Int, Map<Int, List<String>>> {
        val input =
            checkNotNull(CollectionLogScript::class.java.getResourceAsStream("kill_counts.tsv")) {
                "kill_counts.tsv not found"
            }
        val lines = HashMap<Int, MutableMap<Int, List<String>>>()
        input.bufferedReader().use { reader ->
            for (line in reader.readLines()) {
                if (line.isBlank() || line.startsWith("#")) {
                    continue
                }
                val (struct, varp, npcs) = line.split(TAB)
                lines.getOrPut(struct.toInt()) { HashMap() }[varp.toInt()] = npcs.split(',')
            }
        }
        return lines
    }

    internal companion object {
        /**
         * The tradeables b166's login sync added to Ryan's log (re-run on his 20:35 save): ancestral
         * hat/top/bottom, Elidinis' ward, Pharaoh's sceptre, Dragon hunter wand, Mage's book.
         */
        val SYNC_TRADEABLES = listOf(21018, 21021, 21024, 25985, 26945, 30070, 6889)

        /**
         * Ryan's pre-fix rewards (see [grantBarrowsChest]): Ahrim's staff, Dharok's helm, 2 Karil's
         * crossbows; br_deadman_body/legs/cape.
         */
        const val BARROWS_GRANT_ACCOUNT = "god"
        val BARROWS_GRANT = listOf(4710 to 1, 4716 to 1, 4734 to 2, 24189 to 1, 24190 to 1, 24191 to 1)

        /** Client script `collection_draw` (tab, layer, background, text, scrollbar, tab, page). */
        private const val COLLECTION_DRAW = 7797

        private const val TAB = '\u0009'

        /** cs2 notification_display_init: title, text, colour (-1 = the default orange). */
        private const val NOTIFICATION_INIT = 3343

        private const val CHAT_BIT = 1
        private const val POPUP_BIT = 2

        /** Ticks after login before the sync's lines go out (the client must be ready). */
        private const val LOGIN_DELAY = 3

        /** Ticks between queued popups (each toast shows for a few seconds). */
        private const val POPUP_GAP = 6
    }
}
