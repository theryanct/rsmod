package org.rsmod.api.inv

import jakarta.inject.Inject
import org.rsmod.api.config.refs.components
import org.rsmod.api.player.events.interact.LocTDefaultEvents
import org.rsmod.api.player.interact.LocUInteractions
import org.rsmod.api.player.output.UpdateInventory.resendSlot
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onApLocT
import org.rsmod.api.script.onOpLocT
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

public class LocUOpScript
@Inject
private constructor(private val interactions: LocUInteractions, private val objTypes: ObjTypeList) :
    PluginScript() {
    override fun ScriptContext.startup() {
        onOpLocT(components.inv_items) { opLocU(it) }
        // Item-on-loc ap triggers (onApLocU) never fired: only the op was bridged. With no U ap
        // script, interactAp calls apRange(-1) and the use falls back to the op as before (EW2's
        // piping behind a blockrange=no rail needs the ap path).
        onApLocT(components.inv_items) { apLocU(it) }
    }

    private suspend fun ProtectedAccess.apLocU(ap: LocTDefaultEvents.Ap) {
        val objType = ap.objType?.let(objTypes::get) ?: return apRange(-1)
        interactions.interactAp(this, ap.vis, ap.loc, ap.type, objType, inv, ap.comsub)
    }

    private suspend fun ProtectedAccess.opLocU(op: LocTDefaultEvents.Op) {
        val objType = op.objType?.let(objTypes::get) ?: return resendSlot(inv, 0)
        interactions.interactOp(this, op.vis, op.loc, op.type, objType, inv, op.comsub)
    }
}
