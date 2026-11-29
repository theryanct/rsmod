package org.rsmod.content.interfaces.toolbelt

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.invs
import org.rsmod.api.config.refs.modlevels
import org.rsmod.api.player.events.ToolBeltOpenRequest
import org.rsmod.api.player.output.ClientScripts
import org.rsmod.api.player.output.UpdateInventory
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.ui.ifSetEvents
import org.rsmod.api.script.onCommand
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onIfModalButton
import org.rsmod.api.script.onIfOpen
import org.rsmod.api.script.onIfOverlayButton
import org.rsmod.api.script.onOpHeld3
import org.rsmod.api.script.onOpHeld4
import org.rsmod.api.script.onOpHeld5
import org.rsmod.api.type.symbols.name.NameMapping
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.Inventory
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.type.inv.InvTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

private val logger = InlineLogger()

/**
 * The tool belt (Ryan, 2026-11-28): a persistent store for tools that every skill treats as
 * carried (`api/player/tools`: hasTool / bestTool). Opened with right-click "Tool belt" on the
 * inventory tab button or `::toolbelt`.
 *
 * - Clicking a tool in the side panel ("Belt") or "Fill" puts tools on the belt; one per group
 *   (`tool_belt.tsv`), and belting a better tier hands the old one back.
 * - Clicking a belted tool (any Withdraw op) or "Empty" takes tools back into the inventory.
 * - Materials get tool ops ([ToolMaterialEdits]) so knife/tinderbox/chisel/needle/pipe/pestle
 *   work from the belt too.
 * - The side tab in place of Friends (`interfaces.tool_belt_side`, gameframe SideTabs) always
 *   shows the belted tools, packed to the front (the panel fits 28; the belt holds 37). Click one
 *   to take it back; deposit through the window (inventory tab "Tool belt" or `::toolbelt`).
 */
class ToolBeltScript
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val invTypes: InvTypeList,
    private val names: NameMapping,
    private val protectedAccess: ProtectedAccessLauncher,
) : PluginScript() {
    // Lazy, not built in startup(): other scripts may inject their own (never started) instance.
    private val tools by lazy { ToolBeltTools.load(names.objs) }

    override fun ScriptContext.startup() {
        logger.info { "Tool belt: ${tools.byObj.size} tools." }
        if (tools.missing.isNotEmpty()) {
            logger.warn { "Tool belt: unknown objs in tool_belt.tsv: ${tools.missing}" }
        }

        onEvent<ToolBeltOpenRequest> { player.launchBelt() }
        onCommand("toolbelt") {
            modLevel = modlevels.admin
            desc = "Open your tool belt"
            cheat { player.launchBelt() }
        }

        val comps = ToolBeltComponents
        onIfModalButton(comps.side_items) {
            when (it.op) {
                IfButtonOp.Op1 -> deposit(it.comsub, quiet = false)
                IfButtonOp.Op10 -> examine(inv[it.comsub])
                else -> Unit
            }
        }
        onIfModalButton(comps.items) {
            when (it.op) {
                IfButtonOp.Op10 -> examine(belt()[it.comsub])
                else -> withdraw(it.comsub, quiet = false)
            }
        }
        onIfModalButton(comps.fill) { fill() }
        onIfModalButton(comps.empty) { empty() }
        for (button in comps.quantity_buttons) {
            onIfModalButton(button) {}
        }

        onIfOpen(interfaces.tool_belt_side) { player.drawTab() }
        onIfOverlayButton(comps.tab_items) { player.clickTab(comsub, op) }

        // Ryan: the tab only listed the belt. Tools carry an inventory "Belt" op: ours from
        // ToolBeltOpEdits, axes / pickaxes from the Woodcutting / Mining editors (skilling).
        // Bind whichever slot each belt tool's (packed) iops put it in.
        for (id in tools.byObj.keys) {
            val obj = objTypes.getOrDefault(id, null) ?: continue
            when (obj.iop.indexOfFirst { it.equals(BELT_OP, ignoreCase = true) } + 1) {
                3 -> onOpHeld3(obj) { beltFromInv(it.slot) }
                4 -> onOpHeld4(obj) { beltFromInv(it.slot) }
                5 -> onOpHeld5(obj) { beltFromInv(it.slot) }
            }
        }
    }

    private fun ProtectedAccess.beltFromInv(slot: Int) {
        // Withdraw-side window may be open: it redraws from the belt on the next sendBelt.
        deposit(slot, quiet = false)
    }

    /**
     * The side tab: slot 0 is the belt's controls (the toolkit icon: Fill / Empty), then the
     * belted tools (Withdraw / Remove). Tools in the inventory go on with their "Belt" op or Fill.
     */
    private fun Player.clickTab(comsub: Int, op: IfButtonOp) {
        if (comsub == CONTROL_SLOT) {
            when (op) {
                IfButtonOp.Op1,
                IfButtonOp.Op2 -> launchTab { fill() }
                IfButtonOp.Op3 -> launchTab { empty() }
                IfButtonOp.Op10 -> mes("Your tool belt. Fill puts every tool in your inventory on it.")
                else -> Unit
            }
            return
        }
        val beltSlot = tabSlots().getOrNull(comsub - 1) ?: return
        when (op) {
            IfButtonOp.Op10 -> {
                val obj = beltOrNull()?.get(beltSlot) ?: return
                mes(objTypes[obj].desc)
            }
            IfButtonOp.Op1,
            IfButtonOp.Op2 -> launchTab { withdraw(beltSlot, quiet = false) }
            IfButtonOp.Op3 -> launchTab { empty() }
            else -> Unit
        }
    }

    private fun Player.launchTab(block: suspend ProtectedAccess.() -> Unit) {
        protectedAccess.launch(this, busyText = "You're busy right now.", block = block)
    }

    /** Read-only: `null` until something is belted (opening the window creates it). */
    private fun Player.beltOrNull(): Inventory? = invMap[invs.toolbelt]

    /** The belt slots shown in the tab, in tab order (non-empty slots, packed to the front). */
    private fun Player.tabSlots(): List<Int> {
        val belt = beltOrNull() ?: return emptyList()
        return belt.indices.filter { belt[it] != null }.take(TAB_SLOTS - 1)
    }

    private fun Player.drawTab() {
        sendTab()
        ClientScripts.interfaceInvInit(
            player = this,
            inv = tabDisplay(),
            target = ToolBeltComponents.tab_items,
            objRowCount = 4,
            objColCount = 7,
            op1 = "Withdraw<col=ff9040>",
            op2 = "Fill belt<col=ff9040>",
            op3 = "Empty belt<col=ff9040>",
        )
        ifSetEvents(
            ToolBeltComponents.tab_items,
            0 until TAB_SLOTS,
            IfEvent.Op1,
            IfEvent.Op2,
            IfEvent.Op3,
            IfEvent.Op10,
        )
    }

    private fun Player.tabDisplay(): Inventory {
        val display = Inventory.create(invTypes[ToolBeltInvs.tab_display])
        display[CONTROL_SLOT] = InvObj(ToolBeltObjs.controls)
        val belt = beltOrNull() ?: return display
        for ((i, slot) in tabSlots().withIndex()) {
            display[i + 1] = belt[slot]
        }
        return display
    }

    /** Refreshes the side tab's client inv (call after any belt change). */
    private fun Player.sendTab() {
        UpdateInventory.updateInvFull(this, tabDisplay())
    }

    private fun Player.launchBelt() {
        protectedAccess.launch(this, busyText = "You're busy right now.") { openBelt() }
    }

    private fun ProtectedAccess.belt(): Inventory = inv(invs.toolbelt)

    private fun ProtectedAccess.openBelt() {
        val comps = ToolBeltComponents
        ifOpenMainSidePair(ToolBeltInterfaces.main, ToolBeltInterfaces.side)
        // The frame's onload titles it "Tackle Box"; redraw the border with our title.
        runClientScript(STEELBORDER, comps.frame.packed, "Tool belt")
        sendBelt()
        ifSetEvents(
            comps.items,
            0 until belt().size,
            IfEvent.Op1,
            IfEvent.Op2,
            IfEvent.Op3,
            IfEvent.Op4,
            IfEvent.Op5,
            IfEvent.Op10,
        )
        interfaceInvInit(
            inv = inv,
            target = comps.side_items,
            objRowCount = 4,
            objColCount = 7,
            op1 = "Belt<col=ff9040>",
        )
        ifSetEvents(comps.side_items, 0 until inv.size, IfEvent.Op1, IfEvent.Op10)
    }

    /** The window draws inv `tackle_box`: send the belt's contents under that id. */
    private fun ProtectedAccess.sendBelt() {
        val belt = belt()
        val display = Inventory.create(invTypes[ToolBeltInvs.display])
        for (slot in display.indices) {
            display[slot] = belt[slot]
        }
        UpdateInventory.updateInvFull(player, display)
        player.sendTab()
    }

    /** @return `true` if the obj in [slot] went onto the belt. */
    private fun ProtectedAccess.deposit(slot: Int, quiet: Boolean): Boolean {
        val obj = inv[slot] ?: return false
        val tool = tools.byObj[obj.id]
        if (tool == null) {
            if (!quiet) {
                mes("That isn't a tool you can put on your tool belt.")
            }
            return false
        }
        val belt = belt()
        val name = objTypes[obj].name
        val existingSlot =
            belt.indices.firstOrNull { slot ->
                belt[slot]?.let { tools.byObj[it.id] }?.group == tool.group
            }
        if (existingSlot != null) {
            val existing = belt.getValue(existingSlot)
            val existingRank = tools.byObj.getValue(existing.id).rank
            if (existingRank >= tool.rank) {
                if (!quiet) {
                    val owned = objTypes[existing].name
                    mes("Your tool belt already has ${article(owned)}, which is at least as good.")
                }
                return false
            }
            // Better tier: swap it in and hand the old one back in the same slot.
            belt[existingSlot] = InvObj(obj)
            inv[slot] = InvObj(existing)
            val old = objTypes[existing].name.lowercase()
            mes("You swap the $old on your tool belt for the ${name.lowercase()}.")
            sendBelt()
            return true
        }
        val free = belt.indices.firstOrNull { belt[it] == null }
        if (free == null) {
            if (!quiet) {
                mes("Your tool belt is full.")
            }
            return false
        }
        belt[free] = InvObj(obj)
        inv[slot] = null
        if (!quiet) {
            mes("You put the ${name.lowercase()} on your tool belt.")
        }
        sendBelt()
        return true
    }

    /** @return `true` if the tool in belt [slot] went back into the inventory. */
    private fun ProtectedAccess.withdraw(slot: Int, quiet: Boolean): Boolean {
        val belt = belt()
        val obj = belt[slot] ?: return false
        if (invAdd(inv, obj).failure) {
            if (!quiet) {
                mes("You don't have enough inventory space.")
            }
            return false
        }
        belt[slot] = null
        sendBelt()
        return true
    }

    private fun ProtectedAccess.fill() {
        val moved = inv.indices.count { deposit(it, quiet = true) }
        mes(
            if (moved == 0) "You have no tools to put on your tool belt."
            else "You put $moved ${if (moved == 1) "tool" else "tools"} on your tool belt."
        )
    }

    private fun ProtectedAccess.empty() {
        val belt = belt()
        val held = belt.indices.filter { belt[it] != null }
        val moved = held.count { withdraw(it, quiet = true) }
        if (moved < held.size) {
            mes("You don't have enough inventory space for all of your tools.")
        }
    }

    private fun ProtectedAccess.examine(obj: InvObj?) {
        obj ?: return
        mes(objTypes[obj].desc)
    }

    private fun article(name: String): String {
        val lower = name.lowercase()
        return if (lower.first() in "aeiou") "an $lower" else "a $lower"
    }

    private companion object {
        /** Client script `steelborder(component, title)`. */
        private const val STEELBORDER = 227

        /** The side tab's grid: 4 x 7, like the inventory. */
        private const val TAB_SLOTS = 28
        /** Tab slot 0: the belt's own Fill / Empty controls. */
        private const val CONTROL_SLOT = 0
        private const val BELT_OP = "Belt"
    }
}
