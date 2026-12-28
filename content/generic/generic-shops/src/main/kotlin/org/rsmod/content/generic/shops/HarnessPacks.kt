package org.rsmod.content.generic.shops

import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Sir Tiffy Cashien's Temple Knight harness packs (cache iop1=Unpack): Wiki "Initiate harness m" ("It may be opened
 * to obtain initiate armour": sallet, hauberk, cuisse), "Proselyte harness m" (sallet, hauberk, cuisse) and
 * "Proselyte harness f" (sallet, hauberk, tasset). rsmod-backlog#1579.
 */
class HarnessPacks : PluginScript() {
    override fun ScriptContext.startup() {
        for ((pack, pieces) in HarnessObjs.sets) onOpHeld1(pack) { unpack(it.slot, pack, pieces) }
    }

    private fun ProtectedAccess.unpack(slot: Int, pack: ObjType, pieces: List<ObjType>) {
        // The pack's own slot holds one piece, the others need room.
        if (inv.freeSpace() < pieces.size - 1) {
            mes("You don't have enough inventory space to unpack the harness.") // Authored (not Wiki).
            return
        }
        if (invDel(inv, pack, 1, slot = slot).failure) return
        for (piece in pieces) invAdd(inv, piece, 1)
    }
}

internal object HarnessObjs : ObjReferences() {
    /** Pack -> its armour (cache names: basic_tk = Initiate, basic_tk_rank2 = Proselyte). */
    val sets: List<Pair<ObjType, List<ObjType>>> =
        listOf(
                "basic_tk_pack_yellow" to listOf("basic_tk_helm", "basic_tk_body", "basic_tk_legs"),
                "basic_tk_pack_orange" to listOf("basic_tk_rank2_helm", "basic_tk_rank2_body", "basic_tk_rank2_legs"),
                "basic_tk_pack_female" to
                    listOf("basic_tk_rank2_helm", "basic_tk_rank2_body", "basic_tk_rank2_plateskirt"),
            )
            .map { (pack, pieces) -> find(pack) to pieces.map { find(it) } }
}
