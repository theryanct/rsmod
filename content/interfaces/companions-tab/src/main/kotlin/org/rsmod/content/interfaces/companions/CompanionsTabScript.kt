package org.rsmod.content.interfaces.companions

import jakarta.inject.Inject
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.player.features.CompanionRoster
import org.rsmod.api.player.output.ClientScripts
import org.rsmod.api.player.output.UpdateInventory
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.ui.ifOpenSub
import org.rsmod.api.player.ui.ifSetEvents
import org.rsmod.api.script.onIfOpen
import org.rsmod.api.script.onIfOverlayButton
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.inv.InvReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.Inventory
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.type.interf.IfSubType
import org.rsmod.game.type.inv.InvTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Companions side tab (manager: option A, 2026-11-28), in place of the chat-channel tab
 * (gameframe SideTabs). No unused cache side panel has server-fillable text, so it is an item
 * grid: one icon per companion (from [CompanionRoster]; locked ones too) plus a Games necklace.
 *
 * - Companion: op1 Summon / Dismiss (by state), op2 Recall, op3 Details; Details (and Examine)
 *   open a journal page with every companion's tier, affinity progress, perk and unlock hint.
 * - Games necklace: opens the original chat-channel panel on its Grouping tab (minigame list +
 *   teleport); that panel's first tab (Chat-channel, unused here) comes back to Companions.
 * - Redrawn on open and whenever the roster changes ([CompanionRoster.onChanged]).
 *
 * Icons are custom objs (CompanionIcons) with the npc chathead models; locked ones are darkened.
 */
class CompanionsTabScript
@Inject
constructor(
    private val eventBus: EventBus,
    private val invTypes: InvTypeList,
    private val protectedAccess: ProtectedAccessLauncher,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onIfOpen(interfaces.companions_side) { player.drawTab() }
        CompanionRoster.onChanged { player ->
            if (interfaces.companions_side.id in player.ui.overlays.values) player.sendTab()
        }
        onIfOverlayButton(CompanionsTabComponents.items) { player.click(comsub, op) }
        onIfOverlayButton(CompanionsTabComponents.chatchannel_tab) { player.backToTab() }
    }

    /** Grid slots: companions in roster order, then the Minigames slot. */
    private fun Player.slots(): List<CompanionRoster.Entry?> = CompanionRoster.entries(this) + null

    private fun Player.drawTab() {
        sendTab()
        ClientScripts.interfaceInvInit(
            player = this,
            inv = display(),
            target = CompanionsTabComponents.items,
            objRowCount = 4,
            objColCount = 7,
            op1 = "Summon / Dismiss",
            op2 = "Recall",
            op3 = "Details",
        )
        ifSetEvents(
            CompanionsTabComponents.items,
            0 until SLOTS,
            IfEvent.Op1,
            IfEvent.Op2,
            IfEvent.Op3,
            IfEvent.Op10,
        )
    }

    private fun Player.display(): Inventory {
        val display = Inventory.create(invTypes[CompanionsTabInvs.display])
        for ((index, entry) in slots().take(SLOTS).withIndex()) {
            display[index] = InvObj(icon(entry))
        }
        return display
    }

    private fun Player.sendTab() {
        UpdateInventory.updateInvFull(this, display())
    }

    /** Custom icon objs (CompanionIcons): named after the companion, darkened while locked. */
    private fun icon(entry: CompanionRoster.Entry?): ObjType =
        when (entry?.key) {
            null -> CompanionIconObjs.minigames
            "doric" ->
                if (entry.unlocked) CompanionIconObjs.doric else CompanionIconObjs.doric_locked
            "myarm" ->
                if (entry.unlocked) CompanionIconObjs.myarm else CompanionIconObjs.myarm_locked
            else -> CompanionsTabObjs.unknown
        }

    private fun Player.click(slot: Int, op: IfButtonOp) {
        val slots = slots()
        if (slot !in slots.indices) return
        val entry = slots[slot]
        if (entry == null) {
            openMinigames()
            return
        }
        protectedAccess.launch(this, busyText = "You're busy right now.") {
            when (op) {
                IfButtonOp.Op1 -> summonOrDismiss(entry)
                IfButtonOp.Op2 -> recall(entry)
                IfButtonOp.Op3 -> details()
                // Examine: the unlock hint while locked, else the perk line.
                IfButtonOp.Op10 -> mes(if (entry.unlocked) entry.perk else entry.unlockHint)
                else -> Unit
            }
        }
    }

    private fun ProtectedAccess.summonOrDismiss(entry: CompanionRoster.Entry) {
        when {
            !entry.unlocked -> mes(entry.unlockHint)
            entry.active -> CompanionRoster.dismiss(this)
            else -> CompanionRoster.summon(this, entry.key)
        }
    }

    private fun ProtectedAccess.recall(entry: CompanionRoster.Entry) {
        if (!entry.active) {
            mes("${entry.name} isn't with you.")
            return
        }
        CompanionRoster.recall(this)
    }

    private fun ProtectedAccess.details() {
        val lines = mutableListOf<String>()
        for (entry in CompanionRoster.entries(player)) {
            if (lines.isNotEmpty()) lines += ""
            val state =
                when {
                    !entry.unlocked -> "<col=ff0000>Locked</col>"
                    entry.out -> "<col=00ff00>With you</col>"
                    entry.active -> "<col=ffff00>Knocked out</col>"
                    else -> "At home"
                }
            lines += "<col=800000>${entry.name}</col> - $state"
            if (!entry.unlocked) {
                lines += entry.unlockHint
                continue
            }
            val next = entry.nextTierAt
            lines +=
                if (next == null) "Affinity tier ${entry.tier} (max), ${entry.affinity} points"
                else "Affinity tier ${entry.tier}: ${entry.affinity} / $next to the next tier"
            lines += entry.perk
        }
        if (lines.isEmpty()) lines += "No companions are available."
        lines += ""
        lines += "Companions gain affinity while they are with you."
        ifOpenMainModal(CompanionsTabInterfaces.questjournal)
        ifSetText(CompanionsTabComponents.journal_title, "Companions")
        for ((index, component) in CompanionsTabComponents.journal_lines.withIndex()) {
            ifSetText(component, lines.getOrElse(index) { "" })
        }
        val c = CompanionsTabComponents
        ClientScripts.questJournalSize(
            player,
            c.journal_universe.packed,
            c.journal_inner.packed,
            c.journal_container.packed,
            c.journal_scroll.packed,
            c.journal_scrollbar.packed,
            c.journal_textlayer.packed,
        )
        // Scroll height from the line count (the window-size call alone never makes it scroll).
        ClientScripts.questJournalLines(player, minOf(lines.size, c.journal_lines.size))
    }

    /** The original chat-channel panel, on its Grouping tab (as its tab_3 button does). */
    private fun Player.openMinigames() {
        val side7 = components.toplevel_target_side7
        ifOpenSub(interfaces.side_channels, side7, IfSubType.Overlay, eventBus)
        ifOpenSub(
            CompanionsTabInterfaces.grouping,
            CompanionsTabComponents.side_channels_contents,
            IfSubType.Overlay,
            eventBus,
        )
        ifSetEvents(CompanionsTabComponents.grouping_teleport, -1..-1, IfEvent.Op1)
    }

    private fun Player.backToTab() {
        if (interfaces.side_channels.id !in ui.overlays.values) return
        val side7 = components.toplevel_target_side7
        ifOpenSub(interfaces.companions_side, side7, IfSubType.Overlay, eventBus)
    }

    private companion object {
        /** forestry_kit_side's grid shows the client inv forestry_kit (21 slots). */
        const val SLOTS = 21
    }
}

internal object CompanionsTabInterfaces : InterfaceReferences() {
    val questjournal = find("questjournal")
    val grouping = find("grouping")
}

internal object CompanionsTabComponents : ComponentReferences() {
    val items = find("forestry_kit_side:items")
    val chatchannel_tab = find("side_channels:tab_0")
    val side_channels_contents = find("side_channels:contents")
    val grouping_teleport = find("grouping:teleport")
    val journal_title = find("questjournal:title")
    val journal_lines = (1..12).map { find("questjournal:qj$it") }
    val journal_universe = find("questjournal:universe")
    val journal_inner = find("questjournal:inner")
    val journal_container = find("questjournal:container")
    val journal_scroll = find("questjournal:scroll")
    val journal_scrollbar = find("questjournal:scrollbar")
    val journal_textlayer = find("questjournal:textlayer")
}

internal object CompanionsTabInvs : InvReferences() {
    val display = find("forestry_kit")
}

internal object CompanionsTabObjs : ObjReferences() {
    /** A companion the tab has no icon for yet. */
    val unknown = find("myarm_book")
}
