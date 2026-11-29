package org.rsmod.api.inv

import jakarta.inject.Inject
import org.rsmod.api.config.refs.components
import org.rsmod.api.player.interact.HeldInteractions
import org.rsmod.api.player.interact.HeldSubOps
import org.rsmod.api.player.output.GameplayLog
import org.rsmod.api.player.output.UpdateInventory.resendSlot
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.protect.clearPendingAction
import org.rsmod.api.player.ui.IfOverlayButton
import org.rsmod.api.player.ui.IfOverlayDrag
import org.rsmod.api.player.ui.IfOverlaySubOp
import org.rsmod.api.player.ui.ifClose
import org.rsmod.api.script.onIfOverlayButton
import org.rsmod.api.script.onIfOverlayDrag
import org.rsmod.api.script.onIfOverlaySubOp
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Player
import org.rsmod.game.interact.HeldOp
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

public class HeldOpScript
@Inject
private constructor(
    private val eventBus: EventBus,
    private val interactions: HeldInteractions,
    private val protectedAccess: ProtectedAccessLauncher,
    private val objTypes: ObjTypeList,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onIfOverlayButton(components.inv_items) { opHeldButton() }
        onIfOverlaySubOp(components.inv_items) { opHeldSubOp() }
        onIfOverlayDrag(components.inv_items) { dragHeldButton() }
    }

    private fun IfOverlayButton.opHeldButton() {
        if (op == IfButtonOp.Op10) {
            interactions.examine(player, player.inv, comsub)
            return
        }
        val heldOp = op.toHeldOp() ?: throw IllegalStateException("Op not supported: $this")
        player.opHeld(comsub, heldOp)
    }

    private fun Player.opHeld(invSlot: Int, op: HeldOp) {
        // Every inventory op with the label the server resolves it to (Ryan: inventory Rub on
        // teleport jewellery "does nothing" while worn ops work; this shows where the click goes).
        GameplayLog.held(this) {
            val obj = inv[invSlot]
            val type = obj?.let { objTypes[it] }
            val label = type?.iop?.getOrNull(op.slot - 1)
            "slot=$invSlot op=${op.slot} obj=${type?.internalName ?: obj?.id} label=$label " +
                "busy=$isAccessProtected"
        }
        ifClose(eventBus)
        if (isAccessProtected) {
            resendSlot(inv, 0)
            return
        }
        protectedAccess.launch(this) {
            clearPendingAction()
            interactions.interact(this, inv, invSlot, op)
        }
    }

    /**
     * Rev 243 inventory sub-menu (Rub > Burthorpe): the label is the obj's isubopN entry for the
     * parent op. rsprot passes the client's byte raw, and the client sends it 0-BASED (confirmed
     * live 2026-11-29 12:46: Ryan picked Barbarian Outpost, the 2nd entry, the packet said
     * subop=1, and 1-based reading sent him to Burthorpe). Logged raw.
     * Unregistered objs, or an index outside the list, run the parent op (the Rub menu).
     */
    private fun IfOverlaySubOp.opHeldSubOp() {
        val heldOp = op.toHeldOp() ?: return
        val invObj = player.inv[comsub] ?: return
        val type = objTypes[invObj]
        val subs = type.subOps(heldOp.slot)
        val label = subs?.getOrNull(subop)
        GameplayLog.held(player) {
            "subop slot=$comsub op=${heldOp.slot} subop=$subop obj=${type.internalName} " +
                "label=$label subs=${subs?.toList()} busy=${player.isAccessProtected}"
        }
        // ifClose is a Player extension; this handler's receiver is the event.
        player.ifClose(eventBus)
        if (player.isAccessProtected) {
            resendSlot(player.inv, 0)
            return
        }
        val handler = HeldSubOps.handler(type.id)
        protectedAccess.launch(player) {
            clearPendingAction()
            val handled = label != null && handler != null && handler.invoke(this, comsub, label)
            if (!handled) interactions.interact(this, inv, comsub, heldOp)
        }
    }

    private fun UnpackedObjType.subOps(slot: Int): Array<String>? =
        when (slot) {
            1 -> isubop1
            2 -> isubop2
            3 -> isubop3
            4 -> isubop4
            5 -> isubop5
            else -> null
        }

    private fun IfOverlayDrag.dragHeldButton() {
        val fromSlot = selectedSlot ?: return
        val intoSlot = targetSlot ?: return
        player.dragHeld(fromSlot, intoSlot)
    }

    private fun Player.dragHeld(fromSlot: Int, intoSlot: Int) {
        ifClose(eventBus)
        if (isAccessProtected) {
            resendSlot(inv, 0)
            return
        }
        protectedAccess.launch(this) { invMoveToSlot(inv, inv, fromSlot, intoSlot) }
    }

    private fun IfButtonOp.toHeldOp(): HeldOp? =
        when (this) {
            IfButtonOp.Op2 -> HeldOp.Op1
            IfButtonOp.Op3 -> HeldOp.Op2
            IfButtonOp.Op4 -> HeldOp.Op3
            IfButtonOp.Op6 -> HeldOp.Op4
            IfButtonOp.Op7 -> HeldOp.Op5
            else -> null
        }
}
